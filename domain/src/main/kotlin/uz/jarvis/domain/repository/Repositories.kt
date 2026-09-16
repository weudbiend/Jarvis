package uz.jarvis.domain.repository

import kotlinx.coroutines.flow.Flow
import uz.jarvis.domain.assistant.ConversationMessage
import uz.jarvis.domain.contact.Contact
import uz.jarvis.domain.memory.MemoryEntry
import uz.jarvis.domain.memory.MemoryKind
import uz.jarvis.domain.notification.NotificationEvent
import uz.jarvis.domain.notification.NotificationQuery
import uz.jarvis.domain.settings.AssistantSettings
import uz.jarvis.domain.usage.AccountStatus
import uz.jarvis.domain.usage.UsageSummary

/** Long-term memory storage. Everything here is inspectable and deletable (README §56). */
interface MemoryRepository {
    fun observeAll(): Flow<List<MemoryEntry>>
    suspend fun all(): List<MemoryEntry>
    suspend fun remember(kind: MemoryKind, content: String, localOnly: Boolean = false): MemoryEntry
    suspend fun update(entry: MemoryEntry)
    suspend fun forget(id: String)
    suspend fun forgetAll()

    /**
     * Pushes anything not yet mirrored to the account. A no-op while cloud sync
     * is off, which is the default (README §27).
     */
    suspend fun syncPending() = Unit
}

interface ConversationRepository {
    fun observe(conversationId: String): Flow<List<ConversationMessage>>
    suspend fun append(conversationId: String, message: ConversationMessage)
    suspend fun clear(conversationId: String)
    suspend fun clearAll()
}

interface SettingsRepository {
    fun observe(): Flow<AssistantSettings>
    suspend fun current(): AssistantSettings
    suspend fun update(transform: (AssistantSettings) -> AssistantSettings)
}

/** Recent notification context (README §7). */
interface NotificationRepository {
    fun observeRecent(): Flow<List<NotificationEvent>>
    suspend fun query(query: NotificationQuery): List<NotificationEvent>
    suspend fun record(event: NotificationEvent)
    suspend fun removeByKey(key: String)
    suspend fun clear()
}

interface ContactRepository {
    suspend fun search(name: String, limit: Int = 5): List<Contact>
    suspend fun byId(id: String): Contact?
}

interface AuthRepository {
    fun observeSignedIn(): Flow<Boolean>
    suspend fun register(email: String, password: String): Result<Unit>
    suspend fun login(email: String, password: String): Result<Unit>
    suspend fun logout()
    suspend fun deleteAccount(): Result<Unit>
    suspend fun accountStatus(): Result<AccountStatus>
}

interface UsageRepository {
    suspend fun summary(): Result<UsageSummary>
}
