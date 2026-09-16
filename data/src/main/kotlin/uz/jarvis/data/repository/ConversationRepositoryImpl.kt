package uz.jarvis.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import uz.jarvis.data.local.ConversationDao
import uz.jarvis.data.local.ConversationMessageEntity
import uz.jarvis.domain.assistant.ConversationMessage
import uz.jarvis.domain.assistant.MessageRole
import uz.jarvis.domain.repository.ConversationRepository

/** Conversation history, deletable by the user (README §56). */
class ConversationRepositoryImpl(private val dao: ConversationDao) : ConversationRepository {

    override fun observe(conversationId: String): Flow<List<ConversationMessage>> =
        dao.observe(conversationId).map { entities ->
            entities.map { entity ->
                ConversationMessage(
                    id = entity.id,
                    role = runCatching { MessageRole.valueOf(entity.role) }.getOrDefault(MessageRole.USER),
                    content = entity.content,
                    timestampEpochMillis = entity.timestamp,
                )
            }
        }

    override suspend fun append(conversationId: String, message: ConversationMessage) {
        dao.insert(
            ConversationMessageEntity(
                id = message.id,
                conversationId = conversationId,
                role = message.role.name,
                content = message.content,
                timestamp = message.timestampEpochMillis,
                toolName = message.toolCall?.name,
            ),
        )
    }

    override suspend fun clear(conversationId: String) = dao.clear(conversationId)

    override suspend fun clearAll() = dao.clearAll()
}
