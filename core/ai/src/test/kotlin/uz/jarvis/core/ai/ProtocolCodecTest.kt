package uz.jarvis.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.jarvis.domain.automation.Protocol
import uz.jarvis.domain.automation.ProtocolOrigin
import uz.jarvis.domain.automation.ProtocolStep

class ProtocolCodecTest {

    private val tools = setOf("open_app", "click_element", "type_text")

    private val mine = Protocol(
        id = "local-1",
        name = "напиши маме",
        steps = listOf(
            ProtocolStep("open_app", mapOf("app_name" to "Telegram")),
            ProtocolStep("click_element", mapOf("text" to "Мама")),
            ProtocolStep("type_text", mapOf("text" to Protocol.SLOT)),
        ),
        description = "открывает чат с мамой и пишет",
        createdAtEpochMillis = 1,
    )

    private fun decode(text: String) = ProtocolCodec.decode(
        text = text,
        knownTools = tools,
        nowEpochMillis = 99,
        newId = { "new-id" },
    )

    @Test
    fun `a shared protocol survives the trip`() {
        val decoded = decode(ProtocolCodec.encode(listOf(mine)))

        val received = (decoded as ProtocolCodec.Decoded.Protocols).protocols.single()
        assertEquals(mine.name, received.name)
        assertEquals(mine.steps, received.steps)
        assertEquals(mine.description, received.description)
    }

    @Test
    fun `what arrives is marked as somebody else's, with an id of our own`() {
        // An id from outside is an id somebody else chose for your database,
        // and two people swapping protocols must not collide.
        val received = (decode(ProtocolCodec.encode(listOf(mine))) as ProtocolCodec.Decoded.Protocols)
            .protocols.single()

        assertEquals(ProtocolOrigin.IMPORTED, received.origin)
        assertNotEquals(mine.id, received.id)
        assertEquals(99L, received.createdAtEpochMillis)
    }

    @Test
    fun `several go in one document`() {
        val second = mine.copy(id = "local-2", name = "утро")
        val text = ProtocolCodec.encode(listOf(mine, second))

        val received = (decode(text) as ProtocolCodec.Decoded.Protocols).protocols
        assertEquals(listOf("напиши маме", "утро"), received.map { it.name })
    }

    @Test
    fun `a protocol naming a step this phone lacks is refused whole`() {
        /*
         * Not filtered down to the steps we understand: running the first
         * three steps of somebody's plan and stopping in the middle of their
         * bank app is worse than not importing it.
         */
        val exotic = ProtocolCodec.encode(
            listOf(mine.copy(steps = mine.steps + ProtocolStep("pay_invoice", emptyMap()))),
        )

        val rejected = decode(exotic) as ProtocolCodec.Decoded.Rejected
        assertEquals(ProtocolCodec.Reason.UNKNOWN_STEPS, rejected.reason)
    }

    @Test
    fun `anything else pasted in is refused clearly`() {
        assertEquals(
            ProtocolCodec.Reason.NOT_A_PROTOCOL,
            (decode("здравствуйте") as ProtocolCodec.Decoded.Rejected).reason,
        )
        assertEquals(
            ProtocolCodec.Reason.NOT_A_PROTOCOL,
            (decode("""{"kind":"something.else","version":1,"protocols":[]}""") as ProtocolCodec.Decoded.Rejected).reason,
        )
        assertEquals(
            ProtocolCodec.Reason.TOO_NEW,
            (decode("""{"kind":"jarvis.protocols","version":99,"protocols":[]}""") as ProtocolCodec.Decoded.Rejected).reason,
        )
    }

    @Test
    fun `the document says what it is`() {
        val text = ProtocolCodec.encode(listOf(mine))
        assertTrue(text, text.contains(ProtocolCodec.KIND))
    }
}
