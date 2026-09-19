package uz.jarvis.domain.ui

/**
 * One interactive or informative element of the current screen.
 *
 * The identifiers are ordered by how reliable they are, mirroring the
 * interaction hierarchy in README §6.1:
 * resource id -> content description -> visible text -> semantic structure ->
 * coordinates (last resort).
 */
data class UiElement(
    /** Stable handle the agent passes back to click/type tools. */
    val id: String,
    val resourceId: String? = null,
    val contentDescription: String? = null,
    val text: String? = null,
    val className: String? = null,
    val clickable: Boolean = false,
    val longClickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checked: Boolean? = null,
    val enabled: Boolean = true,
    val focused: Boolean = false,
    /**
     * Whether this is the chosen one of a set — the open tab, the picked filter.
     *
     * Without it a tab strip reads as four identical pieces of text and there is
     * no way to tell which one is showing. An agent asked to switch to a tab it
     * was already on tapped it twenty times in a row, because every screen it
     * read back looked exactly like the one before.
     */
    val selected: Boolean = false,
    /** Only used when nothing semantic is available. */
    val bounds: Bounds? = null,
) {
    /** The best label available for this element, for matching and for speech. */
    val label: String?
        get() = text?.takeIf { it.isNotBlank() }
            ?: contentDescription?.takeIf { it.isNotBlank() }
            ?: resourceId?.substringAfterLast('/')

    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val centerX: Int get() = (left + right) / 2
        val centerY: Int get() = (top + bottom) / 2
    }
}

/**
 * A compact description of the current screen.
 *
 * README §17 is explicit that the AI receives a summary, not a raw dump of the
 * accessibility tree; [toPromptText] is what actually reaches the model.
 */
data class UiSnapshot(
    val packageName: String?,
    val appLabel: String?,
    val screenTitle: String?,
    val elements: List<UiElement>,
    val capturedAtEpochMillis: Long,
    /** True when the accessibility service was connected but the window was empty. */
    val empty: Boolean = elements.isEmpty(),
) {
    fun findByText(query: String): List<UiElement> =
        elements.filter { element ->
            element.label?.contains(query, ignoreCase = true) == true
        }

    fun clickable(): List<UiElement> = elements.filter { it.clickable && it.enabled }

    fun editable(): List<UiElement> = elements.filter { it.editable }

    /**
     * Renders the snapshot for the model. Elements are capped and long text is
     * truncated so that a busy screen cannot blow up the context window
     * (README §17, §33 — token cost is a product requirement).
     */
    /**
     * @param maxTextLength how much of a label to send.
     *
     * Sixty, not eighty. Accessibility labels are written to be read aloud, so
     * a single YouTube row arrives as "Воспроизвести видео «24 минуты 55
     * секунд» — на канале «Перейти на канал KINOKOS»" — and forty of those is
     * most of what a step costs. Sixty characters still names the thing; the
     * tail is the screen reader's grammar, not information.
     */
    /**
     * @param withIds false for a screen that is no longer the one on the phone.
     *   Element ids are handles into the *current* reading, so quoting them
     *   from an older screen invites a tap on whatever now holds that number.
     *   Without them the model still knows what was there, and has to name what
     *   it wants by its text — which is what it should be doing anyway.
     */
    fun toPromptText(
        maxElements: Int = DEFAULT_MAX_ELEMENTS,
        maxTextLength: Int = 60,
        withIds: Boolean = true,
    ): String {
        val header = buildString {
            append("app=").append(appLabel ?: packageName ?: "unknown")
            screenTitle?.let { append(" screen=\"").append(it.take(maxTextLength)).append('"') }
            append(" elements=").append(elements.size)
        }
        if (elements.isEmpty()) return "$header\n(no readable elements)"

        val lines = elements.asSequence()
            // An element with no label and no id says nothing: "e20 button" is
            // a line the model cannot act on and pays for on every step.
            .filter { !it.label.isNullOrBlank() || it.resourceId != null }
            .sortedByDescending { it.interactionScore() }
            .take(maxElements)
            .map { element ->
                buildString {
                    if (withIds) append(element.id).append(' ')
                    append(
                        when {
                            element.editable -> "input"
                            element.clickable -> "button"
                            element.scrollable -> "list"
                            else -> "text"
                        },
                    )
                    element.label?.let { append(" \"").append(it.take(maxTextLength)).append('"') }
                    element.resourceId?.let { append(" id=").append(it.substringAfterLast('/')) }
                    element.checked?.let { append(" checked=").append(it) }
                    if (element.selected) append(" selected")
                    if (!element.enabled) append(" disabled")
                }
            }
            .toList()
        return (listOf(header) + lines).joinToString("\n")
    }

    private fun UiElement.interactionScore(): Int {
        var score = 0
        if (editable) score += 5
        if (clickable) score += 4
        if (focused) score += 3
        if (!label.isNullOrBlank()) score += 2
        if (scrollable) score += 1
        return score
    }

    companion object {
        const val DEFAULT_MAX_ELEMENTS = 40

        fun unavailable(reason: String) = UiSnapshot(
            packageName = null,
            appLabel = null,
            screenTitle = reason,
            elements = emptyList(),
            capturedAtEpochMillis = 0L,
            empty = true,
        )
    }
}
