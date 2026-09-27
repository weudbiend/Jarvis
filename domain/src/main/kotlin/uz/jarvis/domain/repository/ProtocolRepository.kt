package uz.jarvis.domain.repository

import kotlinx.coroutines.flow.Flow
import uz.jarvis.domain.automation.Protocol

/** The user's own commands, stored on their phone (README §26). */
interface ProtocolRepository {

    fun observeAll(): Flow<List<Protocol>>

    suspend fun all(): List<Protocol>

    suspend fun save(protocol: Protocol)

    suspend fun delete(id: String)

    suspend fun deleteAll(ids: Collection<String>)
}
