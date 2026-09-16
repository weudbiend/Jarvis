package uz.jarvis.core.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import uz.jarvis.domain.tool.ToolCall

/**
 * Handles the small set of commands that never need the cloud (README §34, §35).
 *
 * This keeps "Jarvis, go back" instant and free, and keeps the assistant useful
 * with no network. Anything it does not recognise falls through to the model —
 * it deliberately does not try to be clever.
 */
class LocalCommandInterpreter(
    private val idGenerator: () -> String = { "local-" + System.nanoTime().toString(36) },
) {

    fun interpret(utterance: String): LocalCommand? {
        val text = utterance.trim().lowercase().removeSurrounding("\"").trim('.', '!', '?')
        if (text.isEmpty()) return null
        val stripped = stripWakeWord(text)

        exactCommands[stripped]?.let { toolName ->
            return LocalCommand(call(toolName), spokenAcknowledgement(toolName))
        }

        openAppPrefixes.firstNotNullOfOrNull { prefix ->
            stripped.takeIf { it.startsWith("$prefix ") }?.removePrefix("$prefix ")?.trim()
        }?.let { appName ->
            // "open telegram" is local; "open telegram and find Aziz" is a plan
            // and belongs to the model (README §21).
            if (appName.isNotBlank() && isPlainAppName(appName)) {
                return LocalCommand(
                    call("open_app", buildJsonObject { put("app_name", appName) }),
                    null,
                )
            }
        }

        volumePattern.find(stripped)?.let { match ->
            val percent = match.groupValues[1].toIntOrNull()
            if (percent != null && percent in 0..100) {
                return LocalCommand(
                    call("set_volume", buildJsonObject { put("percent", JsonPrimitive(percent)) }),
                    null,
                )
            }
        }

        flashlightOn.firstOrNull { stripped.contains(it) }?.let {
            return LocalCommand(
                call("toggle_flashlight", buildJsonObject { put("enabled", JsonPrimitive(true)) }),
                null,
            )
        }
        flashlightOff.firstOrNull { stripped.contains(it) }?.let {
            return LocalCommand(
                call("toggle_flashlight", buildJsonObject { put("enabled", JsonPrimitive(false)) }),
                null,
            )
        }

        return null
    }

    /**
     * True when what follows "open" is just an app name — short, and without a
     * conjunction that would signal a second step.
     */
    private fun isPlainAppName(candidate: String): Boolean {
        val words = candidate.split(WHITESPACE).filter(String::isNotBlank)
        if (words.size > MAX_APP_NAME_WORDS) return false
        return words.none { word -> word in conjunctions }
    }

    private fun stripWakeWord(text: String): String {
        var result = text
        wakeWords.forEach { wake ->
            if (result.startsWith(wake)) {
                result = result.removePrefix(wake).trimStart(',', ' ')
            }
        }
        return result.trim()
    }

    private fun call(name: String, arguments: JsonObject = JsonObject(emptyMap())) =
        ToolCall(id = idGenerator(), name = name, arguments = arguments)

    private fun spokenAcknowledgement(toolName: String): String? = when (toolName) {
        "press_home" -> "Home."
        "press_back" -> "Back."
        else -> null
    }

    private companion object {
        const val MAX_APP_NAME_WORDS = 3

        val WHITESPACE = Regex("\\s+")

        /** Words that turn a one-shot command into a multi-step request. */
        val conjunctions = setOf(
            "and", "then", "after", "also",
            "и", "затем", "потом", "а",
            "va", "keyin", "so'ng", "song",
        )

        val wakeWords = listOf("jarvis", "джарвис", "jarvis,")

        /** Utterance -> tool, for the handful of commands with no arguments. */
        val exactCommands: Map<String, String> = buildMap {
            listOf("go back", "back", "назад", "orqaga").forEach { put(it, "press_back") }
            listOf("home", "go home", "home screen", "домой", "на главный экран", "bosh ekran")
                .forEach { put(it, "press_home") }
            listOf("take a screenshot", "screenshot", "скриншот", "скрин", "skrinshot")
                .forEach { put(it, "take_screenshot") }
            listOf("what's on screen", "read the screen", "что на экране", "ekranda nima bor")
                .forEach { put(it, "read_screen") }
            listOf("recent apps", "последние приложения", "oxirgi ilovalar")
                .forEach { put(it, "press_recents") }
        }

        val openAppPrefixes = listOf("open", "launch", "start", "открой", "запусти", "och", "ochib ber")

        val volumePattern = Regex("(?:volume|громкость|ovoz)\\D{0,20}(\\d{1,3})")

        val flashlightOn = listOf(
            "turn on the flashlight", "turn on flashlight", "flashlight on",
            "включи фонарик", "fonarni yoq", "chiroqni yoq",
        )
        val flashlightOff = listOf(
            "turn off the flashlight", "turn off flashlight", "flashlight off",
            "выключи фонарик", "fonarni o'chir", "chiroqni o'chir",
        )
    }
}

/** A command resolved without the cloud. */
data class LocalCommand(
    val call: ToolCall,
    /** Optional canned reply; when null the tool's own summary is spoken. */
    val acknowledgement: String?,
)
