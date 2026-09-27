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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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

/**
 * A command the user made themselves.
 *
 * The steps are one JSON document rather than a table of their own: a
 * protocol is only ever read and written whole, and a second table would buy
 * joins nobody needs.
 */
@Entity(tableName = "protocol")
data class ProtocolEntity(
    @PrimaryKey val id: String,
    val name: String,
    val steps: String,
    val description: String?,
    val reply: String?,
    val createdAt: Long,
    val origin: String,
    val author: String? = null,
)

@Dao
interface ProtocolDao {
    @Query("SELECT * FROM protocol ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ProtocolEntity>>

    @Query("SELECT * FROM protocol ORDER BY createdAt DESC")
    suspend fun all(): List<ProtocolEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(protocol: ProtocolEntity)

    @Query("DELETE FROM protocol WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM protocol WHERE id IN (:ids)")
    suspend fun deleteAll(ids: Collection<String>)
}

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
    entities = [MemoryEntity::class, ConversationMessageEntity::class, ProtocolEntity::class],
    version = 3,
    exportSchema = true,
)
abstract class JarvisDatabase : RoomDatabase() {
    abstract fun memoryDao(): MemoryDao
    abstract fun conversationDao(): ConversationDao
    abstract fun protocolDao(): ProtocolDao

    companion object {
        const val NAME = "jarvis.db"

        /**
         * Adds the user's own commands.
         *
         * Written by hand rather than dropped and recreated: by the time this
         * ships, a phone already holds memories and conversations somebody
         * asked JARVIS to keep, and a protocol table is not worth any of them.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `protocol` (" +
                        "`id` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`steps` TEXT NOT NULL, " +
                        "`description` TEXT, " +
                        "`reply` TEXT, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`origin` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
            }
        }

        /**
         * Records who wrote a protocol.
         *
         * Its own migration rather than a change to the one above, because
         * the table as the one above creates it is already on a phone: a
         * migration that has run is history, and rewriting history here means
         * one device gets a column twice and another never gets it at all.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `protocol` ADD COLUMN `author` TEXT")
            }
        }

        /**
         * Opens the database. Deliberately no destructive fallback: a schema
         * change must ship a migration rather than quietly deleting what the
         * user asked JARVIS to remember (master instruction §76).
         */
        fun create(context: Context): JarvisDatabase =
            Room.databaseBuilder(context, JarvisDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
    }
}
