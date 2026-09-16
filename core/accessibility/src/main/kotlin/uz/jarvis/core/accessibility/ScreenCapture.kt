package uz.jarvis.core.accessibility

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.Executor
import kotlin.coroutines.resume

/**
 * Captures the screen through the accessibility service (API 30+).
 *
 * Screenshots are written to the app's cache, used, and deleted — they are
 * never kept around (README §55, §56).
 */
class ScreenCapture(
    private val cacheDir: File,
    private val executor: Executor = Executor { command -> command.run() },
) {

    val isSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    sealed interface Result {
        data class Captured(val file: File) : Result
        data class Failed(val reason: String) : Result
    }

    suspend fun capture(): Result {
        if (!isSupported) {
            return Result.Failed("Screenshots need Android 11 or newer")
        }
        val service: AccessibilityService = JarvisAccessibilityService.Connection.current()
            ?: return Result.Failed("The accessibility service is not running")

        val bitmap = takeScreenshotBitmap(service) ?: return Result.Failed("The system refused the screenshot")
        return try {
            val file = File.createTempFile("screen-", ".png", cacheDir)
            file.outputStream().use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, COMPRESSION_QUALITY, stream)
            }
            Result.Captured(file)
        } catch (error: java.io.IOException) {
            Result.Failed("Could not write the screenshot: ${error.message}")
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun takeScreenshotBitmap(service: AccessibilityService): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { continuation ->
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                executor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        val bitmap = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            ?.copy(Bitmap.Config.ARGB_8888, false)
                        screenshot.hardwareBuffer.close()
                        continuation.resume(bitmap)
                    }

                    override fun onFailure(errorCode: Int) {
                        continuation.resume(null)
                    }
                },
            )
        }
    }

    private companion object {
        const val COMPRESSION_QUALITY = 90
    }
}
