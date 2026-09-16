package uz.jarvis.domain.ui

/**
 * Visual fallback for screens the accessibility tree cannot explain
 * (README §18). Implemented against the backend's vision endpoint, because the
 * AI provider key never lives in the APK.
 *
 * This is a fallback by design: semantic information is always tried first.
 */
interface ScreenAnalyzer {
    val isAvailable: Boolean

    /**
     * @param imagePath local file the screenshot was written to.
     * @param question what the agent needs to know about the image.
     */
    suspend fun describe(imagePath: String, question: String?): Result<String>
}
