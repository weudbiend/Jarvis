package uz.jarvis.domain.automation

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A command the user made themselves: a name and the steps behind it.
 *
 * The cheapest request is the one nobody has to think about. "Открой телеграм
 * и напиши маме привет" costs a call to a model the first time, because
 * somebody has to work out what it means; the tenth time it is the same seven
 * taps in the same order, and paying to have them thought out again is paying
 * for nothing. A protocol is those taps, kept under the name the user gave
 * them, and running one costs nothing at all.
 *
 * It is not a script in the sense we spent weeks getting away from. Nothing
 * here is written by us for every app in advance: a protocol is written for
 * one user's phone, by them or by the model on their behalf, and when it stops
 * working the model is still there to do the job properly and repair it.
 */
@Serializable
data class Protocol(
    val id: String,
    /** What the user says to run it: "напиши маме", "утро". */
    val name: String,
    /** The steps, in order. */
    val steps: List<ProtocolStep>,
    /** What it does, for the list screen. Optional, and the user's words. */
    val description: String? = null,
    /** What JARVIS says when it finishes, if the protocol wants the last word. */
    val reply: String? = null,
    /**
     * Who wrote it, when they chose to say.
     *
     * Travels with a shared protocol so the person who receives it knows
     * whose instructions their phone is about to follow, and so that somebody
     * who makes good ones is known for it.
     */
    val author: String? = null,
    @SerialName("created_at") val createdAtEpochMillis: Long = 0,
    /** Where it came from, which decides what the list screen says about it. */
    val origin: ProtocolOrigin = ProtocolOrigin.MINE,
) {

    /**
     * Whether any step does something the user would not want done by
     * surprise, which is what an imported protocol has to be checked for.
     */
    fun touchesAnythingSensitive(sensitiveTools: Set<String>): Boolean =
        steps.any { it.tool in sensitiveTools }

    companion object {
        /**
         * The placeholder a protocol leaves for what the user says after its
         * name: "напиши маме {текст}" run as "напиши маме что опаздываю".
         *
         * One slot, deliberately. Two would need the user to say which is
         * which, and a protocol whose invocation needs explaining is not
         * saving anybody anything.
         */
        const val SLOT = "{текст}"

        /** Also accepted, because the model writes in English as often as not. */
        const val SLOT_EN = "{text}"
    }
}

@Serializable
data class ProtocolStep(
    /** The tool to run, by the name the registry knows it by. */
    val tool: String,
    /** Its arguments, as text; [Protocol.SLOT] in any value is substituted. */
    val arguments: Map<String, String> = emptyMap(),
) {

    /** This step with the spoken remainder put into any slot it left. */
    fun filled(spoken: String): ProtocolStep = copy(
        arguments = arguments.mapValues { (_, value) ->
            value.replace(Protocol.SLOT, spoken).replace(Protocol.SLOT_EN, spoken)
        },
    )

    /** Whether this step is waiting for something the user has to say. */
    val needsSpokenText: Boolean
        get() = arguments.values.any { it.contains(Protocol.SLOT) || it.contains(Protocol.SLOT_EN) }
}

enum class ProtocolOrigin {
    /** Written on this phone, by the user or by JARVIS on their behalf. */
    MINE,

    /** Received from somebody else and accepted by the user. */
    IMPORTED,
}
