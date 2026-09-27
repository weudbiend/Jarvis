package uz.jarvis.core.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import uz.jarvis.domain.automation.Protocol
import uz.jarvis.domain.automation.ProtocolOrigin
import uz.jarvis.domain.automation.ProtocolStep

/**
 * Protocols as text, so they can be sent to somebody.
 *
 * A protocol is worth more when it can be given away: one person works out how
 * to make their bank app pay a bill, and everybody they send it to has it. The
 * carrier is deliberately dull — a short JSON document, shared through
 * whatever the phone already shares text with — because anything cleverer
 * would need an account, a server and somebody's permission.
 *
 * What comes back from a share is somebody else's instructions for your phone,
 * and it is treated that way: ids and origin are not taken from the document,
 * a step naming a tool this phone does not have is refused rather than
 * silently dropped, and nothing runs until the person has seen the steps
 * written out and said yes. See [decode] and the import screen.
 */
object ProtocolCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    @Serializable
    private data class Envelope(
        /** What this document is, so a wrong paste fails clearly. */
        val kind: String = KIND,
        /** The shape of the document, for when it has to change. */
        val version: Int = VERSION,
        val protocols: List<Shared>,
    )

    @Serializable
    private data class Shared(
        val name: String,
        val steps: List<Step>,
        val description: String? = null,
        val reply: String? = null,
        /** Who made it, when they said. Never trusted for anything but display. */
        val author: String? = null,
    )

    @Serializable
    private data class Step(
        val tool: String,
        @SerialName("arguments") val arguments: Map<String, String> = emptyMap(),
    )

    /** One or more protocols as a document to send. */
    fun encode(protocols: List<Protocol>): String = json.encodeToString(
        Envelope.serializer(),
        Envelope(
            protocols = protocols.map { protocol ->
                Shared(
                    name = protocol.name,
                    steps = protocol.steps.map { Step(it.tool, it.arguments) },
                    description = protocol.description,
                    reply = protocol.reply,
                    author = protocol.author,
                )
            },
        ),
    )

    sealed interface Decoded {
        data class Protocols(val protocols: List<Protocol>) : Decoded

        /** Why this text is not a set of protocols, in words for the user. */
        data class Rejected(val reason: Reason) : Decoded
    }

    enum class Reason {
        /** Not a JARVIS protocol document at all — the wrong thing was pasted. */
        NOT_A_PROTOCOL,

        /** The right shape, from a newer JARVIS than this one. */
        TOO_NEW,

        /** It names steps this phone has no tool for. */
        UNKNOWN_STEPS,

        /** It parses, and there is nothing in it. */
        EMPTY,
    }

    /**
     * Reads a shared document.
     *
     * @param knownTools the tools this phone actually has. A protocol that
     *   names anything else is refused outright: half a protocol would run the
     *   first three steps of somebody's plan and stop in the middle of their
     *   bank app, which is worse than not importing it.
     * @param newId ids are minted here, never taken from the document — two
     *   people importing each other's protocols must not collide, and an id
     *   from outside is an id somebody else chose for your database.
     */
    fun decode(
        text: String,
        knownTools: Set<String>,
        nowEpochMillis: Long,
        newId: () -> String,
    ): Decoded {
        val envelope = runCatching { json.decodeFromString(Envelope.serializer(), text.trim()) }.getOrNull()
            ?: return Decoded.Rejected(Reason.NOT_A_PROTOCOL)
        if (envelope.kind != KIND) return Decoded.Rejected(Reason.NOT_A_PROTOCOL)
        if (envelope.version > VERSION) return Decoded.Rejected(Reason.TOO_NEW)

        val usable = envelope.protocols.filter { it.name.isNotBlank() && it.steps.isNotEmpty() }
        if (usable.isEmpty()) return Decoded.Rejected(Reason.EMPTY)
        if (usable.any { shared -> shared.steps.any { it.tool !in knownTools } }) {
            return Decoded.Rejected(Reason.UNKNOWN_STEPS)
        }

        return Decoded.Protocols(
            usable.map { shared ->
                Protocol(
                    id = newId(),
                    name = shared.name.trim(),
                    steps = shared.steps.map { ProtocolStep(it.tool, it.arguments) },
                    description = shared.description?.trim()?.takeIf { it.isNotEmpty() },
                    reply = shared.reply?.trim()?.takeIf { it.isNotEmpty() },
                    author = shared.author?.trim()?.take(MAX_AUTHOR_LENGTH)?.takeIf { it.isNotEmpty() },
                    createdAtEpochMillis = nowEpochMillis,
                    origin = ProtocolOrigin.IMPORTED,
                )
            },
        )
    }

    /**
     * A name is a name, not a paragraph.
     *
     * It arrives from outside and is shown on a card next to somebody's own
     * commands, so it is cut to a length that cannot push the rest of the
     * screen out of the way.
     */
    private const val MAX_AUTHOR_LENGTH = 40

    const val KIND = "jarvis.protocols"
    const val VERSION = 1
}
