package uz.jarvis.feature.settings

/**
 * The editor's own words for the things JARVIS can do.
 *
 * Every tool already carries a name and a description — but those are written
 * for the model, in English, and they say things like "Element id from the last
 * read_screen". A person building a command needs "Нажать на кнопку" and an
 * example, in their own language, and the two audiences are not going to be
 * served by one sentence. So the model keeps its contract and the editor keeps
 * this table.
 *
 * A tool missing from here still appears in the editor, under its own name and
 * its own English description: unknown is better than hidden, and the day
 * somebody adds a capability it is usable before anybody writes it a label.
 */
internal object ActionCatalog {

    /** What each action is called and what it does, for a person. */
    data class Copy(val label: Int, val hint: Int)

    private val copy: Map<String, Copy> = mapOf(
        "open_app" to Copy(R.string.action_open_app, R.string.action_open_app_hint),
        "close_app" to Copy(R.string.action_close_app, R.string.action_close_app_hint),
        "click_element" to Copy(R.string.action_click, R.string.action_click_hint),
        "long_click_element" to Copy(R.string.action_long_click, R.string.action_long_click_hint),
        "type_text" to Copy(R.string.action_type, R.string.action_type_hint),
        "press_enter" to Copy(R.string.action_enter, R.string.action_enter_hint),
        "scroll" to Copy(R.string.action_scroll, R.string.action_scroll_hint),
        "scroll_to_text" to Copy(R.string.action_scroll_to, R.string.action_scroll_to_hint),
        "swipe" to Copy(R.string.action_swipe, R.string.action_swipe_hint),
        "press_back" to Copy(R.string.action_back, R.string.action_back_hint),
        "press_home" to Copy(R.string.action_home, R.string.action_home_hint),
        "press_recents" to Copy(R.string.action_recents, R.string.action_recents_hint),
        "open_url" to Copy(R.string.action_open_url, R.string.action_open_url_hint),
        "share_to_app" to Copy(R.string.action_share, R.string.action_share_hint),
        "call_contact" to Copy(R.string.action_call, R.string.action_call_hint),
        "send_sms" to Copy(R.string.action_sms, R.string.action_sms_hint),
        "set_volume" to Copy(R.string.action_volume, R.string.action_volume_hint),
        "toggle_flashlight" to Copy(R.string.action_flashlight, R.string.action_flashlight_hint),
        "create_reminder" to Copy(R.string.action_reminder, R.string.action_reminder_hint),
        "create_calendar_event" to Copy(R.string.action_calendar, R.string.action_calendar_hint),
        "web_search" to Copy(R.string.action_web_search, R.string.action_web_search_hint),
    )

    /** What to call each field, when the tool's own wording is for the model. */
    private val fieldLabels: Map<String, Int> = mapOf(
        "app_name" to R.string.field_app,
        "text" to R.string.field_text,
        "field" to R.string.field_target_field,
        "direction" to R.string.field_direction,
        "contact" to R.string.field_contact,
        "message" to R.string.field_message,
        "url" to R.string.field_url,
        "query" to R.string.field_query,
        "percent" to R.string.field_percent,
        "title" to R.string.field_title,
        "element_id" to R.string.field_element_id,
    )

    /**
     * Ready answers for a field, offered as taps rather than as a blank box.
     *
     * "Нажать на… что?" is the question that stops somebody two steps into
     * their first command. A row of the buttons every app has — поиск,
     * отправить, назад — is not a substitute for typing what they want, it is
     * a way of showing them what kind of thing goes in the box.
     */
    private val examples: Map<String, Int> = mapOf(
        "click_element/text" to R.array.examples_click,
        "long_click_element/text" to R.array.examples_click,
        "type_text/text" to R.array.examples_type,
        "type_text/field" to R.array.examples_field,
        "press_enter/field" to R.array.examples_field,
        "scroll_to_text/text" to R.array.examples_scroll_to,
        "web_search/query" to R.array.examples_query,
    )

    fun copyFor(tool: String): Copy? = copy[tool]

    fun fieldLabel(parameter: String): Int? = fieldLabels[parameter]

    fun examplesFor(tool: String, parameter: String): Int? = examples["$tool/$parameter"]

    /**
     * Fields that name an installed app, which is a list and not a sentence.
     *
     * Typing "Телеграм" works — the resolver is forgiving — but nobody should
     * have to guess at spelling when the phone knows exactly which apps it
     * has.
     */
    fun isAppField(parameter: String): Boolean = parameter == "app_name"

    /**
     * Actions that have no business inside a saved command.
     *
     * Saving a protocol from inside a protocol, and asking what protocols
     * exist, are things to say to JARVIS, not steps in a sequence.
     */
    val hidden: Set<String> = setOf("save_protocol", "list_protocols", "take_screenshot")
}
