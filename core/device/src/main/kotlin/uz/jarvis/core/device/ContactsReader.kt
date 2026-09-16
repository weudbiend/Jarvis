package uz.jarvis.core.device

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uz.jarvis.core.common.Text
import uz.jarvis.domain.contact.Contact
import uz.jarvis.domain.contact.ContactMatch
import uz.jarvis.domain.repository.ContactRepository

/**
 * Contact lookup over the address book (README §13).
 *
 * When two people share a name, the caller gets [ContactMatch.Ambiguous] and
 * JARVIS asks — it never guesses which Aziz you meant.
 */
class ContactsReader(private val context: Context) : ContactRepository {

    private val hasPermission: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    override suspend fun search(name: String, limit: Int): List<Contact> = withContext(Dispatchers.IO) {
        if (!hasPermission || name.isBlank()) return@withContext emptyList()
        val byId = linkedMapOf<String, MutableList<Contact.PhoneNumber>>()
        val names = mutableMapOf<String, String>()

        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            PROJECTION,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} LIKE ?",
            arrayOf("%${name.trim()}%"),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} ASC",
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
            val nameIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
            val numberIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            val typeIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.TYPE)

            while (cursor.moveToNext()) {
                val id = cursor.getString(idIndex) ?: continue
                names[id] = cursor.getString(nameIndex) ?: continue
                val number = cursor.getString(numberIndex) ?: continue
                val label = labelFor(cursor.getInt(typeIndex))
                byId.getOrPut(id) { mutableListOf() } += Contact.PhoneNumber(number, label)
            }
        }

        byId.entries
            .map { (id, numbers) -> Contact(id, names[id].orEmpty(), numbers.distinctBy { it.number }) }
            .sortedByDescending { Text.similarity(it.displayName, name) }
            .take(limit)
    }

    override suspend fun byId(id: String): Contact? = withContext(Dispatchers.IO) {
        if (!hasPermission) return@withContext null
        search(name = "", limit = 1).firstOrNull { it.id == id }
    }

    /** Resolves a spoken name, keeping ambiguity explicit (README §13). */
    suspend fun match(name: String): ContactMatch {
        val candidates = search(name, limit = MAX_CANDIDATES)
        return when {
            candidates.isEmpty() -> ContactMatch.None
            candidates.size == 1 -> ContactMatch.Single(candidates.first())
            else -> {
                val best = candidates.first()
                val runnerUp = candidates[1]
                val bestScore = Text.similarity(best.displayName, name)
                val runnerUpScore = Text.similarity(runnerUp.displayName, name)
                if (bestScore - runnerUpScore >= CLEAR_WINNER_MARGIN) {
                    ContactMatch.Single(best)
                } else {
                    ContactMatch.Ambiguous(candidates)
                }
            }
        }
    }

    private fun labelFor(type: Int): String? = when (type) {
        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE -> "mobile"
        ContactsContract.CommonDataKinds.Phone.TYPE_HOME -> "home"
        ContactsContract.CommonDataKinds.Phone.TYPE_WORK -> "work"
        else -> null
    }

    private companion object {
        const val MAX_CANDIDATES = 5
        const val CLEAR_WINNER_MARGIN = 0.2

        val PROJECTION = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
        )
    }
}
