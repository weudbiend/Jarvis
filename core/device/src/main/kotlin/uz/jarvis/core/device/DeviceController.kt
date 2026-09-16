package uz.jarvis.core.device

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger

/**
 * Small, boring device actions: volume, flashlight, launching apps and URLs
 * (README §19, §50).
 *
 * Everything here is synchronous and local, which is exactly why these commands
 * are allowed to run offline (README §35).
 */
class DeviceController(
    private val context: Context,
    private val logger: Logger = NoOpLogger,
) {

    private val audioManager: AudioManager?
        get() = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val cameraManager: CameraManager?
        get() = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager

    fun setMediaVolumePercent(percent: Int): Boolean {
        val manager = audioManager ?: return false
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = (max * percent.coerceIn(0, 100)) / 100
        return try {
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            true
        } catch (error: SecurityException) {
            // Do Not Disturb can block volume changes on some devices.
            logger.warn(TAG, "Volume change refused by the system", error)
            false
        }
    }

    fun currentMediaVolumePercent(): Int {
        val manager = audioManager ?: return 0
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).takeIf { it > 0 } ?: return 0
        return manager.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
    }

    val hasFlashlight: Boolean
        get() = context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_FLASH)

    fun setFlashlight(enabled: Boolean): Boolean {
        if (!hasFlashlight) return false
        val manager = cameraManager ?: return false
        return try {
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return false
            manager.setTorchMode(cameraId, enabled)
            true
        } catch (error: CameraAccessException) {
            logger.warn(TAG, "Torch unavailable", error)
            false
        } catch (error: IllegalArgumentException) {
            logger.warn(TAG, "Torch unavailable", error)
            false
        }
    }

    fun launchApp(packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return startSafely(intent)
    }

    fun openUrl(url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (uri.scheme !in ALLOWED_URL_SCHEMES) return false
        return startSafely(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openDialer(number: String): Boolean =
        startSafely(
            Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )

    fun placeCall(number: String): Boolean =
        startSafely(
            Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )

    fun startSafely(intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (error: android.content.ActivityNotFoundException) {
        logger.warn(TAG, "No activity can handle ${intent.action}", error)
        false
    } catch (error: SecurityException) {
        logger.warn(TAG, "Not allowed to start ${intent.action}", error)
        false
    }

    val androidRelease: String get() = Build.VERSION.RELEASE ?: "unknown"

    private companion object {
        const val TAG = "DeviceController"
        val ALLOWED_URL_SCHEMES = setOf("http", "https")
    }
}
