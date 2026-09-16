package uz.jarvis.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import uz.jarvis.core.memory.MemoryPolicy
import uz.jarvis.data.local.MemoryDao
import uz.jarvis.data.local.MemoryEntity
import uz.jarvis.domain.memory.MemoryEntry
import uz.jarvis.domain.memory.MemoryKind
import uz.jarvis.domain.repository.MemoryRepository
import java.util.UUID

/**
 * Long-term memory, on device.
 *
 * Cloud sync is opt-in (README §27 privacy settings); until the user turns it
 * on, memory never leaves the phone. [MemoryPolicy] refuses credentials before
 * anything is written (README §26, §30).
 */
class MemoryRepositoryImpl(
    private val dao: MemoryDao,
    private val clock: () -> Long = System::currentTimeMillis,
) : MemoryRepository {

    override fun observeAll(): Flow<List<MemoryEntry>> =
        dao.observeAll().map { entities -> entities.map(MemoryEntity::toDomain) }

    override suspend fun all(): List<MemoryEntry> = dao.all().map(MemoryEntity::toDomain)

    override suspend fun remember(kind: MemoryKind, content: String, localOnly: Boolean): MemoryEntry {
        MemoryPolicy.rejectionReason(content)?.let { reason -> throw IllegalArgumentException(reason) }
        val now = clock()
        val entry = MemoryEntry(
            id = UUID.randomUUID().toString(),
            kind = kind,
            content = content.trim(),
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
            approved = true,
            localOnly = localOnly,
        )
        dao.upsert(entry.toEntity())
        return entry
    }

    override suspend fun update(entry: MemoryEntry) {
        MemoryPolicy.rejectionReason(entry.content)?.let { reason -> throw IllegalArgumentException(reason) }
        dao.upsert(entry.copy(updatedAtEpochMillis = clock()).toEntity())
    }

    override suspend fun forget(id: String) = dao.delete(id)

    override suspend fun forgetAll() = dao.deleteAll()
}

internal fun MemoryEntity.toDomain() = MemoryEntry(
    id = id,
    kind = runCatching { MemoryKind.valueOf(kind) }.getOrDefault(MemoryKind.FACT),
    content = content,
    createdAtEpochMillis = createdAt,
    updatedAtEpochMillis = updatedAt,
    approved = approved,
    localOnly = localOnly,
)

internal fun MemoryEntry.toEntity() = MemoryEntity(
    id = id,
    kind = kind.name,
    content = content,
    createdAt = createdAtEpochMillis,
    updatedAt = updatedAtEpochMillis,
    approved = approved,
    localOnly = localOnly,
)
