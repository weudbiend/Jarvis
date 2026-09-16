package uz.jarvis.data.repository

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uz.jarvis.data.remote.JarvisApi
import uz.jarvis.data.remote.VisionRequest
import uz.jarvis.domain.ui.ScreenAnalyzer
import java.io.File
import java.io.IOException

/**
 * Visual fallback (README §18): the screenshot goes to our backend, which calls
 * the vision model. One image, one question, nothing retained.
 */
class BackendScreenAnalyzer(
    private val api: JarvisApi,
    private val languageProvider: suspend () -> String,
    private val isOnline: () -> Boolean,
) : ScreenAnalyzer {

    override val isAvailable: Boolean get() = isOnline()

    override suspend fun describe(imagePath: String, question: String?): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val bytes = File(imagePath).readBytes()
                if (bytes.size > MAX_IMAGE_BYTES) {
                    return@withContext Result.failure(
                        IllegalArgumentException("The screenshot is too large to analyse"),
                    )
                }
                val response = api.vision(
                    VisionRequest(
                        question = question,
                        imageBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
                        language = languageProvider(),
                    ),
                )
                Result.success(response.description)
            } catch (error: IOException) {
                Result.failure(error)
            } catch (error: retrofit2.HttpException) {
                Result.failure(error)
            }
        }

    private companion object {
        const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
    }
}
