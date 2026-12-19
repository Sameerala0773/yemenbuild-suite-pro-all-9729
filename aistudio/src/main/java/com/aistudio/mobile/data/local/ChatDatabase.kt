package com.aistudio.mobile.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.aistudio.mobile.data.models.AttachmentItem
import com.aistudio.mobile.data.models.ChatMessage
import com.aistudio.mobile.data.models.GroundingSource
import com.aistudio.mobile.data.models.MessageRole
import com.aistudio.mobile.data.models.PromptSession
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val modelId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val messageCount: Int,
    val totalTokens: Int
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("sessionId")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val role: String,
    val text: String,
    val attachmentsJson: String,
    val timestamp: Long,
    val tokenCount: Int,
    val modelId: String,
    val errorMessage: String?,
    val sourcesJson: String,
    val imageBase64: String?
)

@Entity(tableName = "prompt_templates")
data class PromptTemplateEntity(
    @PrimaryKey val id: String,
    val title: String,
    val content: String,
    val modelId: String,
    val createdAt: Long
)

@Entity(tableName = "media_items")
data class MediaItemEntity(
    @PrimaryKey val id: String,
    val type: String, // image | tts | transcript
    val prompt: String,
    val contentPreview: String,
    val createdAt: Long
)

@Entity(tableName = "usage_logs")
data class UsageLogEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val modelId: String,
    val tokensUsed: Int,
    val timestamp: Long
)

@Dao
interface ChatDao {
    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC")
    fun observeSessions(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC")
    suspend fun getAllSessionsOnce(): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE title LIKE '%' || :query || '%' ORDER BY updatedAt DESC")
    fun searchSessions(query: String): Flow<List<SessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: SessionEntity)

    @Query("DELETE FROM sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: String)

    @Query("DELETE FROM sessions")
    suspend fun clearAllSessions()

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getMessagesForSession(sessionId: String): List<MessageEntity>

    @Query("SELECT * FROM messages ORDER BY timestamp ASC")
    suspend fun getAllMessagesOnce(): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessage(message: MessageEntity)

    // Room v2: Prompt Templates
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTemplate(template: PromptTemplateEntity)

    @Query("SELECT * FROM prompt_templates ORDER BY createdAt DESC")
    suspend fun getAllTemplatesOnce(): List<PromptTemplateEntity>

    // Room v2: Media Items
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMediaItem(item: MediaItemEntity)

    @Query("SELECT * FROM media_items ORDER BY createdAt DESC")
    suspend fun getAllMediaItemsOnce(): List<MediaItemEntity>

    // Room v2: Usage Logs
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUsageLog(log: UsageLogEntity)

    @Query("SELECT * FROM usage_logs ORDER BY timestamp DESC")
    suspend fun getAllUsageLogsOnce(): List<UsageLogEntity>
}

@Database(
    entities = [
        SessionEntity::class,
        MessageEntity::class,
        PromptTemplateEntity::class,
        MediaItemEntity::class,
        UsageLogEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class ChatDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao

    companion object {
        @Volatile
        private var INSTANCE: ChatDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `prompt_templates` (
                        `id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `modelId` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )"""
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `media_items` (
                        `id` TEXT NOT NULL,
                        `type` TEXT NOT NULL,
                        `prompt` TEXT NOT NULL,
                        `contentPreview` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )"""
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `usage_logs` (
                        `id` TEXT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `modelId` TEXT NOT NULL,
                        `tokensUsed` INTEGER NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )"""
                )
            }
        }

        fun getInstance(context: Context): ChatDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ChatDatabase::class.java,
                    "ai_studio_mobile.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

object EntityMappers {
    fun SessionEntity.toModel() = PromptSession(
        id = id,
        title = title,
        modelId = modelId,
        createdAt = createdAt,
        updatedAt = updatedAt,
        messageCount = messageCount,
        totalTokens = totalTokens
    )

    fun PromptSession.toEntity() = SessionEntity(
        id = id,
        title = title,
        modelId = modelId,
        createdAt = createdAt,
        updatedAt = updatedAt,
        messageCount = messageCount,
        totalTokens = totalTokens
    )

    fun MessageEntity.toModel(): ChatMessage {
        val attachments = mutableListOf<AttachmentItem>()
        runCatching {
            val arr = JSONArray(attachmentsJson)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                attachments.add(
                    AttachmentItem(
                        id = obj.optString("id"),
                        uriString = obj.optString("uriString"),
                        displayName = obj.optString("displayName"),
                        mimeType = obj.optString("mimeType"),
                        sizeBytes = obj.optLong("sizeBytes")
                    )
                )
            }
        }
        val sources = mutableListOf<GroundingSource>()
        runCatching {
            val arr = JSONArray(sourcesJson)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                sources.add(
                    GroundingSource(
                        title = obj.optString("title"),
                        url = obj.optString("url")
                    )
                )
            }
        }
        return ChatMessage(
            id = id,
            sessionId = sessionId,
            role = if (role == "user") MessageRole.USER else MessageRole.MODEL,
            text = text,
            attachments = attachments,
            timestamp = timestamp,
            tokenCount = tokenCount,
            modelId = modelId,
            errorMessage = errorMessage,
            groundingSources = sources,
            imageBase64 = imageBase64
        )
    }

    fun ChatMessage.toEntity(): MessageEntity {
        val attArr = JSONArray().apply {
            attachments.forEach {
                put(JSONObject().apply {
                    put("id", it.id)
                    put("uriString", it.uriString)
                    put("displayName", it.displayName)
                    put("mimeType", it.mimeType)
                    put("sizeBytes", it.sizeBytes)
                })
            }
        }
        val srcArr = JSONArray().apply {
            groundingSources.forEach {
                put(JSONObject().apply {
                    put("title", it.title)
                    put("url", it.url)
                })
            }
        }
        return MessageEntity(
            id = id,
            sessionId = sessionId,
            role = role.apiValue,
            text = text,
            attachmentsJson = attArr.toString(),
            timestamp = timestamp,
            tokenCount = tokenCount,
            modelId = modelId,
            errorMessage = errorMessage,
            sourcesJson = srcArr.toString(),
            imageBase64 = imageBase64
        )
    }
}
