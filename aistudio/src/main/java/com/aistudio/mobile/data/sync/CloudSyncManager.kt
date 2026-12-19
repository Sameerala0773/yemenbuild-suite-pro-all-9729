package com.aistudio.mobile.data.sync

import com.aistudio.mobile.data.local.ChatDao
import com.aistudio.mobile.data.local.SessionEntity
import com.suite.shareddb.DatabaseSyncProvider
import com.suite.shareddb.SyncResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class SyncConfig(
    val provider: DatabaseSyncProvider = DatabaseSyncProvider.LOCAL_ROOM,
    val firebaseProjectId: String = "",
    val firebaseApiKey: String = "",
    val firebaseIdToken: String = "",
    val supabaseUrl: String = "",
    val supabaseAnonKey: String = "",
    val appsScriptUrl: String = ""
)

class CloudSyncManager(private val dao: ChatDao) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun exportFullBackupJson(): String = withContext(Dispatchers.IO) {
        val sessions = dao.getAllSessionsOnce()
        val messages = dao.getAllMessagesOnce()
        val templates = dao.getAllTemplatesOnce()
        val usageLogs = dao.getAllUsageLogsOnce()

        val root = JSONObject().apply {
            put("schemaVersion", 2)
            put("exportedAt", System.currentTimeMillis())
            put("sessions", JSONArray().apply {
                sessions.forEach { s ->
                    put(JSONObject().apply {
                        put("id", s.id)
                        put("title", s.title)
                        put("modelId", s.modelId)
                        put("createdAt", s.createdAt)
                        put("updatedAt", s.updatedAt)
                        put("messageCount", s.messageCount)
                        put("totalTokens", s.totalTokens)
                    })
                }
            })
            put("messagesCount", messages.size)
            put("templatesCount", templates.size)
            put("usageLogsCount", usageLogs.size)
        }
        root.toString(2)
    }

    suspend fun syncSessions(config: SyncConfig): SyncResult = withContext(Dispatchers.IO) {
        val sessions = dao.getAllSessionsOnce()
        return@withContext when (config.provider) {
            DatabaseSyncProvider.LOCAL_ROOM -> SyncResult(
                provider = config.provider,
                success = true,
                message = "البيانات محفوظة محلياً في Room v2 (${sessions.size} محادثة).",
                syncedCount = sessions.size
            )
            DatabaseSyncProvider.FIREBASE_FIRESTORE -> syncToFirestore(config, sessions)
            DatabaseSyncProvider.SUPABASE -> syncToSupabase(config, sessions)
            DatabaseSyncProvider.APPS_SCRIPT -> syncToAppsScript(config, sessions)
        }
    }

    private fun syncToFirestore(config: SyncConfig, sessions: List<SessionEntity>): SyncResult {
        if (config.firebaseProjectId.isBlank()) {
            return SyncResult(
                DatabaseSyncProvider.FIREBASE_FIRESTORE,
                false,
                "أدخل Firebase Project ID أولاً."
            )
        }
        var okCount = 0
        var lastError = ""
        sessions.forEach { s ->
            val keyParam = if (config.firebaseApiKey.isNotBlank()) "?key=${config.firebaseApiKey}" else ""
            val url = "https://firestore.googleapis.com/v1/projects/${config.firebaseProjectId}/databases/(default)/documents/sessions/${s.id}$keyParam"
            val body = JSONObject().apply {
                put("fields", JSONObject().apply {
                    put("title", JSONObject().put("stringValue", s.title))
                    put("modelId", JSONObject().put("stringValue", s.modelId))
                    put("messageCount", JSONObject().put("integerValue", s.messageCount.toString()))
                    put("totalTokens", JSONObject().put("integerValue", s.totalTokens.toString()))
                    put("updatedAt", JSONObject().put("integerValue", s.updatedAt.toString()))
                })
            }
            val reqBuilder = Request.Builder()
                .url(url)
                .patch(body.toString().toRequestBody(jsonType))
            if (config.firebaseIdToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${config.firebaseIdToken}")
            }
            runCatching {
                client.newCall(reqBuilder.build()).execute().use { res ->
                    if (res.isSuccessful) okCount++ else lastError = "HTTP ${res.code}"
                }
            }.onFailure { lastError = it.message ?: "خطأ شبكة" }
        }
        return if (okCount == sessions.size) {
            SyncResult(DatabaseSyncProvider.FIREBASE_FIRESTORE, true, "تمت مزامنة $okCount محادثة مع Firebase Firestore.", okCount)
        } else {
            SyncResult(DatabaseSyncProvider.FIREBASE_FIRESTORE, okCount > 0, "تمت مزامنة $okCount/${sessions.size}. ($lastError)", okCount)
        }
    }

    private fun syncToSupabase(config: SyncConfig, sessions: List<SessionEntity>): SyncResult {
        val baseUrl = config.supabaseUrl.trimEnd('/')
        if (baseUrl.isBlank() || config.supabaseAnonKey.isBlank()) {
            return SyncResult(DatabaseSyncProvider.SUPABASE, false, "أدخل Supabase URL و Anon Key أولاً.")
        }
        val payload = JSONArray().apply {
            sessions.forEach { s ->
                put(JSONObject().apply {
                    put("id", s.id)
                    put("title", s.title)
                    put("model_id", s.modelId)
                    put("message_count", s.messageCount)
                    put("total_tokens", s.totalTokens)
                    put("updated_at", s.updatedAt)
                })
            }
        }
        val req = Request.Builder()
            .url("$baseUrl/rest/v1/sessions")
            .header("apikey", config.supabaseAnonKey)
            .header("Authorization", "Bearer ${config.supabaseAnonKey}")
            .header("Prefer", "resolution=merge-duplicates")
            .post(payload.toString().toRequestBody(jsonType))
            .build()

        return runCatching {
            client.newCall(req).execute().use { res ->
                if (res.isSuccessful) {
                    SyncResult(DatabaseSyncProvider.SUPABASE, true, "تمت مزامنة ${sessions.size} محادثة مع Supabase.", sessions.size)
                } else {
                    SyncResult(DatabaseSyncProvider.SUPABASE, false, "فشل Supabase (HTTP ${res.code}): ${res.body?.string()?.take(120)}")
                }
            }
        }.getOrElse {
            SyncResult(DatabaseSyncProvider.SUPABASE, false, "خطأ اتصال بـ Supabase: ${it.message}")
        }
    }

    private fun syncToAppsScript(config: SyncConfig, sessions: List<SessionEntity>): SyncResult {
        if (config.appsScriptUrl.isBlank()) {
            return SyncResult(DatabaseSyncProvider.APPS_SCRIPT, false, "أدخل رابط Google Apps Script Web App أولاً.")
        }
        val payload = JSONObject().apply {
            put("action", "sync_sessions")
            put("timestamp", System.currentTimeMillis())
            put("sessions", JSONArray().apply {
                sessions.forEach { s ->
                    put(JSONObject().apply {
                        put("id", s.id)
                        put("title", s.title)
                        put("modelId", s.modelId)
                        put("messageCount", s.messageCount)
                        put("totalTokens", s.totalTokens)
                        put("updatedAt", s.updatedAt)
                    })
                }
            })
        }
        val req = Request.Builder()
            .url(config.appsScriptUrl.trim())
            .post(payload.toString().toRequestBody(jsonType))
            .build()

        return runCatching {
            client.newCall(req).execute().use { res ->
                if (res.isSuccessful) {
                    SyncResult(DatabaseSyncProvider.APPS_SCRIPT, true, "تم إرسال ${sessions.size} محادثة إلى Google Sheets.", sessions.size)
                } else {
                    SyncResult(DatabaseSyncProvider.APPS_SCRIPT, false, "فشل Apps Script (HTTP ${res.code}).")
                }
            }
        }.getOrElse {
            SyncResult(DatabaseSyncProvider.APPS_SCRIPT, false, "خطأ اتصال بـ Apps Script: ${it.message}")
        }
    }
}
