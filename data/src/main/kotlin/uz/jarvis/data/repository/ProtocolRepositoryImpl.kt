package uz.jarvis.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import uz.jarvis.data.local.ProtocolDao
import uz.jarvis.data.local.ProtocolEntity
import uz.jarvis.domain.automation.Protocol
import uz.jarvis.domain.automation.ProtocolOrigin
import uz.jarvis.domain.automation.ProtocolStep
import uz.jarvis.domain.repository.ProtocolRepository

/**
 * The user's own commands, on their phone and nowhere else.
 *
 * Protocols are not synced to the account even when memory sync is on: they
 * are a list of things this phone can be made to do, which is a more useful
 * thing to steal than a shopping list. Sharing one is an act the user
 * performs, once, on purpose.
 */
class ProtocolRepositoryImpl(
    private val dao: ProtocolDao,
    private val logger: Logger = NoOpLogger,
) : ProtocolRepository {

    private val json = Json { ignoreUnknownKeys = true }

    private val stepsSerializer = ListSerializer(ProtocolStep.serializer())

    override fun observeAll(): Flow<List<Protocol>> =
        dao.observeAll().map { rows -> rows.mapNotNull(::toProtocol) }

    override suspend fun all(): List<Protocol> = dao.all().mapNotNull(::toProtocol)

    override suspend fun save(protocol: Protocol) {
        dao.upsert(
            ProtocolEntity(
                id = protocol.id,
                name = protocol.name,
                steps = json.encodeToString(stepsSerializer, protocol.steps),
                description = protocol.description,
                reply = protocol.reply,
                author = protocol.author,
                createdAt = protocol.createdAtEpochMillis,
                origin = protocol.origin.name,
            ),
        )
    }

    override suspend fun delete(id: String) = dao.delete(id)

    override suspend fun deleteAll(ids: Collection<String>) {
        if (ids.isNotEmpty()) dao.deleteAll(ids)
    }

    /**
     * A row, or null when its steps will not parse.
     *
     * A protocol written by a newer version of the app, or a row somebody has
     * been at with a database editor, is skipped rather than allowed to crash
     * the screen that lists it — but it is logged, because silently losing
     * something the user made is not acceptable either.
     */
    private fun toProtocol(entity: ProtocolEntity): Protocol? {
        val steps = runCatching { json.decodeFromString(stepsSerializer, entity.steps) }
            .onFailure { logger.warn(TAG, "Protocol \"${entity.name}\" will not parse and was skipped", it) }
            .getOrNull() ?: return null
        return Protocol(
            id = entity.id,
            name = entity.name,
            steps = steps,
            description = entity.description,
            reply = entity.reply,
            author = entity.author,
            createdAtEpochMillis = entity.createdAt,
            origin = runCatching { ProtocolOrigin.valueOf(entity.origin) }.getOrDefault(ProtocolOrigin.MINE),
        )
    }

    private companion object {
        const val TAG = "Protocols"
    }
}
