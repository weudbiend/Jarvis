package uz.jarvis.domain.contact

/** A contact resolved from the device address book (README §13). */
data class Contact(
    val id: String,
    val displayName: String,
    val phoneNumbers: List<PhoneNumber>,
) {
    data class PhoneNumber(val number: String, val label: String?)

    val primaryNumber: String? get() = phoneNumbers.firstOrNull()?.number
}

/**
 * Contact lookup never silently picks a winner: when several people match,
 * JARVIS asks (README §13 — "should ask for clarification instead of randomly
 * selecting one").
 */
sealed interface ContactMatch {
    data class Single(val contact: Contact) : ContactMatch
    data class Ambiguous(val candidates: List<Contact>) : ContactMatch
    data object None : ContactMatch
}
