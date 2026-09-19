package uz.jarvis.core.ai

import uz.jarvis.core.common.Clock
import uz.jarvis.domain.assistant.InputChannel
import uz.jarvis.domain.memory.MemoryEntry
import uz.jarvis.domain.memory.ShortTermContext
import uz.jarvis.domain.settings.AssistantSettings
import uz.jarvis.domain.ui.UiObserver
import uz.jarvis.domain.ui.UiSnapshot
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Builds the compact context the model receives.
 *
 * README §17, §28 and §55 all point the same way: send the minimum that makes
 * the next decision possible — not the whole screen, not the whole history, and
 * not memory the user never approved.
 *
 * "Minimum" is not "nothing", and that distinction is the point of this class.
 * A model asked to interpret "открой телеграм" with no idea what time it is,
 * whether the words were spoken or typed, or what is on the screen has to guess
 * at all three, and it guesses badly in exactly the situations where being
 * wrong is most visible.
 */
class AgentContextBuilder(
    private val memoryProvider: suspend () -> List<MemoryEntry>,
    private val shortTermProvider: suspend (String) -> ShortTermContext?,
    /** JARVIS's own package, so its window can be named as its own (README §17). */
    private val selfPackage: String? = null,
    /**
     * The screen as it was when the user called JARVIS.
     *
     * Consulted only when there is nothing better to send — our own window is
     * in front, or nothing is readable at all. Both of those used to mean the
     * model was told nothing about a screen the user is looking at while they
     * talk to it. See [InvocationScreen].
     */
    private val screenWhenCalled: () -> UiSnapshot? = { null },
    private val clock: Clock = Clock.SYSTEM,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val maxMemoryEntries: Int = 12,
    private val maxScreenElements: Int = 40,
) {

    suspend fun memoryContext(): String? {
        val entries = memoryProvider()
            .filter { it.approved }
            .takeLast(maxMemoryEntries)
        if (entries.isEmpty()) return null
        return buildString {
            entries.forEach { entry ->
                append("- [").append(entry.kind.name.lowercase()).append("] ")
                appendLine(entry.content.take(200))
            }
        }.trim()
    }

    suspend fun conversationContext(conversationId: String): String? =
        shortTermProvider(conversationId)?.toPromptText()?.takeIf { it.isNotBlank() }

    /**
     * The facts about this moment that are neither the screen nor the history.
     *
     * The input channel matters more than it looks: a spoken request has been
     * through a recogniser and may be a misheard word, while a typed one is
     * exactly what the user meant. A model that knows which it is stops treating
     * a typo as a command and stops treating a real command as a typo.
     */
    fun deviceContext(settings: AssistantSettings, channel: InputChannel): String = buildString {
        val now = Instant.ofEpochMilli(clock.nowEpochMillis()).atZone(zone)
        append("local time: ").append(TIME_FORMAT.format(now))
        append(" (").append(zone.id).append(")\n")
        append("assistant language: ").append(settings.language.tag).append('\n')
        // How the user asked to be spoken to used to ride along with the memory
        // block, which is null until they have approved a memory — so on a fresh
        // install, which is everyone at first, the model was never told. It
        // belongs here, where it is sent every turn.
        append("tone the user chose: ").append(settings.style.name.lowercase())
        append(", ").append(settings.verbosity.name.lowercase()).append(" answers\n")
        append("input: ")
        append(
            when (channel) {
                InputChannel.VOICE -> "spoken, transcribed by the device's speech recogniser"
                InputChannel.TEXT -> "typed by the user"
            },
        )
    }

    /**
     * The current screen, or null when there is nothing readable to send.
     *
     * When our own window is in front the snapshot says so in words. Otherwise
     * the model reads a screen full of JARVIS's own buttons, concludes the app
     * it was asked to open is not there, and reports a failure to a user who is
     * simply looking at the assistant while typing the next request.
     *
     * @param detail how much of the screen leaves the device. See [ScreenDetail].
     */
    suspend fun screenContext(
        uiObserver: UiObserver,
        detail: ScreenDetail = ScreenDetail.FULL,
        /**
         * A screen already read this step, to describe instead of reading again.
         *
         * Verifying an action reads the screen, and then the step read it a
         * second time to send to the model — two walks of the whole tree, a
         * tenth of a second each, on every step of every request. The verifier
         * already hands its snapshot back; this takes it.
         */
        alreadyRead: UiSnapshot? = null,
    ): String? {
        if (!uiObserver.isConnected) return null
        val snapshot = alreadyRead?.takeIf { !it.empty } ?: uiObserver.snapshot()
        if (snapshot.empty) {
            // Nothing readable now. The screen they called from is the only
            // thing anybody can say about where they are, so say that rather
            // than nothing.
            val remembered = screenWhenCalled()?.takeIf { !it.empty } ?: return null
            return "(nothing is readable on screen right now; this is what the user was looking " +
                "at when they called you — name things by their text, the ids are gone)\n" +
                rendered(remembered, detail)
        }
        val text = snapshot.toPromptText(
            maxElements = when (detail) {
                ScreenDetail.FULL -> maxScreenElements
                ScreenDetail.HEADER_ONLY -> 0
            },
        )
        val isSelf = selfPackage != null && snapshot.packageName == selfPackage
        return if (isSelf) {
            "(this is JARVIS's own window — the user is talking to you, " +
                "which says nothing about whether an earlier action worked)\n$text" +
                behind(detail)
        } else {
            text
        }
    }

    /**
     * The screen the user was on when they called, appended to our own.
     *
     * "Нажми отправить" is about their screen, not ours, and the panel being in
     * front is not a reason to answer that we cannot see anything. The note says
     * plainly that this is a moment ago rather than now: an element id from it
     * may no longer exist, and a tool that cannot find one says so.
     */
    private fun behind(detail: ScreenDetail): String {
        val remembered = screenWhenCalled()?.takeIf { !it.empty } ?: return ""
        if (selfPackage != null && remembered.packageName == selfPackage) return ""
        return "\n\n(what the user was looking at when they called you — a moment ago, " +
            "not necessarily still exactly this; name things by their text, the ids are gone)\n" +
            rendered(remembered, detail)
    }

    /**
     * A screen that is not the one in front, written without element ids.
     *
     * The ids belong to the live reading, and the device resolves them against
     * it: quoting e7 from a screen that has since moved means tapping whatever
     * now sits at that number. The words are still true, so the words are what
     * gets sent.
     */
    private fun rendered(snapshot: UiSnapshot, detail: ScreenDetail): String = snapshot.toPromptText(
        maxElements = when (detail) {
            ScreenDetail.FULL -> maxScreenElements
            ScreenDetail.HEADER_ONLY -> 0
        },
        withIds = false,
    )

    private companion object {
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm")
    }
}

/**
 * How much of the screen is worth sending, which is what
 * [uz.jarvis.domain.settings.PrivacySettings.minimiseDataSentToCloud] decides.
 *
 * That setting had a switch in the privacy screen and no effect anywhere in the
 * app; this is where it becomes true. Its own wording is the rule — send what a
 * tool needs, not whole screens — so with it on, a turn that has not acted yet
 * sends only which app is in front, and the contents of the screen travel only
 * once something is being done to them.
 */
enum class ScreenDetail {
    /** Which app and which screen, and nothing that is written on it. */
    HEADER_ONLY,

    /** The elements too, so the model can name the thing to tap. */
    FULL,
}
