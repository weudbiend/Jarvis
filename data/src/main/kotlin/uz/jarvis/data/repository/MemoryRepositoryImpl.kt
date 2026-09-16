package uz.jarvis.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import uz.jarvis.core.memory.MemoryPolicy
import uz.jarvis.data.remote.CreateMemoryRequest
import uz.jarvis.data.remote.JarvisApi
import uz.jarvis.data.local.MemoryDao
import uz.jarvis.data.local.MemoryEntity
import uz.jarvis.domain.memory.MemoryEntry
import uz.jarvis.domain.memory.MemoryKind
import uz.jarvis.domain.repository.MemoryRepository
import java.util.UUID

/**
 * Long-term memory, on device.
 *
 * The phone is the source of truth. Cloud sync is opt-in (README §27): while it
 * is off — the default — nothing leaves the device, and entries marked
 * `localOnly` never leave it at all. Mirroring is best effort: a failed upload
 * must not lose what the user asked JARVIS to remember.
 *
 * [MemoryPolicy] refuses credentials before anything is written (README §26,
 * master instruction §62).
 */
class MemoryRepositoryImpl(
    private val dao: MemoryDao,
    private val api: JarvisApi,
    private val syncEnabled: suspend () -> Boolean,
    private val logger: Logger = NoOpLogger,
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
        if (!localOnly) mirrorToCloud(entry)
        return entry
    }

    override suspend fun update(entry: MemoryEntry) {
        MemoryPolicy.rejectionReason(entry.content)?.let { reason -> throw IllegalArgumentException(reason) }
        dao.upsert(entry.copy(updatedAtEpochMillis = clock()).toEntity())
    }

    override suspend fun forget(id: String) {
        val remoteId = dao.all().firstOrNull { it.id == id }?.remoteId
        dao.delete(id)
        if (remoteId != null) {
            runCatching { api.deleteMemory(remoteId) }
                .onFailure { error -> logger.warn(TAG, "Could not delete the cloud copy", error) }
        }
    }

    override suspend fun forgetAll() {
        val remoteIds = dao.all().mapNotNull { it.remoteId }
        dao.deleteAll()
        remoteIds.forEach { remoteId ->
            runCatching { api.deleteMemory(remoteId) }
                .onFailure { error -> logger.warn(TAG, "Could not delete the cloud copy", error) }
        }
    }

    /**
     * Pushes anything written while sync was off or the network was down.
     * Called after sign-in and when the user enables sync.
     */
    override suspend fun syncPending() {
        if (!syncEnabled()) return
        dao.notYetSynced().forEach { entity -> mirrorToCloud(entity.toDomain()) }
    }

    private suspend fun mirrorToCloud(entry: MemoryEntry) {
        if (!syncEnabled()) return
        runCatching { api.createMemory(CreateMemoryRequest(entry.kind.name, entry.content)) }
            .onSuccess { remote -> dao.markSynced(entry.id, remote.id) }
            .onFailure { error ->
                // The local copy stands; the next syncPending() will retry.
                logger.warn(TAG, "Could not mirror a memory entry to the account", error)
            }
    }

    private companion object {
        const val TAG = "MemoryRepository"
    }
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

internal fun MemoryEntry.toEntity(remoteId: String? = null) = MemoryEntity(
    id = id,
    remoteId = remoteId,
    kind = kind.name,
    content = content,
    createdAt = createdAtEpochMillis,
    updatedAt = updatedAtEpochMillis,
    approved = approved,
    localOnly = localOnly,
)
