package uz.jarvis.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/**
 * On-device storage (README §26, §56).
 *
 * Only two things are persisted: long-term memory and conversation history —
 * both of which the user can inspect and delete. Notifications are deliberately
 * not stored on disk.
 */
@Entity(tableName = "memory")
data class MemoryEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val content: String,
    val createdAt: Long,
    val updatedAt: Long,
    val approved: Boolean,
    val localOnly: Boolean,
    /** Set once the entry has been mirrored to the account, when sync is on. */
    val remoteId: String? = null,
)

@Entity(tableName = "conversation_message")
data class ConversationMessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val timestamp: Long,
    val toolName: String? = null,
)

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memory ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memory ORDER BY updatedAt DESC")
    suspend fun all(): List<MemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: MemoryEntity)

    @Query("DELETE FROM memory WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM memory")
    suspend fun deleteAll()

    @Query("SELECT * FROM memory WHERE remoteId IS NULL AND localOnly = 0")
    suspend fun notYetSynced(): List<MemoryEntity>

    @Query("UPDATE memory SET remoteId = :remoteId WHERE id = :id")
    suspend fun markSynced(id: String, remoteId: String)
}

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversation_message WHERE conversationId = :conversationId ORDER BY timestamp ASC")
    fun observe(conversationId: String): Flow<List<ConversationMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: ConversationMessageEntity)

    @Query("DELETE FROM conversation_message WHERE conversationId = :conversationId")
    suspend fun clear(conversationId: String)

    @Query("DELETE FROM conversation_message")
    suspend fun clearAll()
}

@Database(
    entities = [MemoryEntity::class, ConversationMessageEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class JarvisDatabase : RoomDatabase() {
    abstract fun memoryDao(): MemoryDao
    abstract fun conversationDao(): ConversationDao

    companion object {
        const val NAME = "jarvis.db"

        /**
         * Opens the database. Deliberately no destructive fallback: a schema
         * change must ship a migration rather than quietly deleting what the
         * user asked JARVIS to remember (master instruction §76).
         */
        fun create(context: Context): JarvisDatabase =
            Room.databaseBuilder(context, JarvisDatabase::class.java, NAME).build()
    }
}
