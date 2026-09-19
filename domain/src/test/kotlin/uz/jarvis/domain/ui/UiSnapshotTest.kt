package uz.jarvis.domain.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiSnapshotTest {

    private fun element(
        id: String,
        text: String? = null,
        clickable: Boolean = false,
        editable: Boolean = false,
    ) = UiElement(id = id, text = text, clickable = clickable, editable = editable)

    private fun snapshot(elements: List<UiElement>) = UiSnapshot(
        packageName = "org.telegram.messenger",
        appLabel = "Telegram",
        screenTitle = "Chat with Aziz",
        elements = elements,
        capturedAtEpochMillis = 1L,
    )

    @Test
    fun `keeps the prompt small on a busy screen`() {
        val many = (1..200).map { index -> element("e$index", text = "row $index") }

        val rendered = snapshot(many).toPromptText(maxElements = 10)

        // The README is explicit that the model gets a summary, not a dump.
        assertEquals(11, rendered.lines().size)
        assertTrue(rendered.lines().first().contains("elements=200"))
    }

    @Test
    fun `an element with nothing to say is left out`() {
        // "e20 button" with no label and no id is a line the model cannot act
        // on, and every screen of every step was paying for a handful of them.
        val rendered = snapshot(
            listOf(
                element("e1", text = "Send", clickable = true),
                element("e2", clickable = true),
            ),
        ).toPromptText()

        assertTrue(rendered, rendered.contains("e1"))
        assertTrue(rendered, !rendered.contains("e2"))
    }

    @Test
    fun `puts interactive elements first`() {
        val rendered = snapshot(
            listOf(
                element("e1", text = "just a label"),
                element("e2", text = "Message", editable = true),
                element("e3", text = "Send", clickable = true),
            ),
        ).toPromptText(maxElements = 2)

        val lines = rendered.lines().drop(1)
        assertTrue(lines[0].contains("e2"))
        assertTrue(lines[1].contains("e3"))
    }

    @Test
    fun `truncates long text instead of shipping it whole`() {
        val rendered = snapshot(listOf(element("e1", text = "x".repeat(500)))).toPromptText(maxTextLength = 20)
        assertFalse(rendered.contains("x".repeat(21)))
    }

    @Test
    fun `an unavailable screen says so rather than pretending to be empty`() {
        val unavailable = UiSnapshot.unavailable("Accessibility service is not running")
        assertTrue(unavailable.empty)
        assertTrue(unavailable.toPromptText().contains("no readable elements"))
    }

    @Test
    fun `finds elements by any visible label`() {
        val snapshot = snapshot(
            listOf(
                element("e1", text = "Aziz Karimov"),
                UiElement(id = "e2", contentDescription = "Send message"),
            ),
        )

        assertEquals(listOf("e1"), snapshot.findByText("aziz").map { it.id })
        assertEquals(listOf("e2"), snapshot.findByText("send").map { it.id })
    }
}
