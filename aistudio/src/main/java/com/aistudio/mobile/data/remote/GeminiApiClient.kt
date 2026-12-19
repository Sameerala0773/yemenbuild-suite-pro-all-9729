package com.aistudio.mobile.data.remote

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.aistudio.mobile.data.models.AiModel
import com.aistudio.mobile.data.models.AttachmentItem
import com.aistudio.mobile.data.models.ChatMessage
import com.aistudio.mobile.data.models.GroundingSource
import com.aistudio.mobile.data.models.ModelCategory
import com.aistudio.mobile.data.models.RunSettings
import com.aistudio.mobile.data.models.StreamEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class GeminiApiClient(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun fetchAvailableModels(apiKey: String): Result<List<AiModel>> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("أدخل مفتاح Gemini API أولاً."))
        }
        try {
            val url = "$BASE_URL/models?key=$apiKey"
            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("خطأ API (${response.code}): ${extractError(body)}"))
                }
                val arr = JSONObject(body).optJSONArray("models") ?: JSONArray()
                val models = mutableListOf<AiModel>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val fullName = obj.optString("name")
                    val id = fullName.removePrefix("models/")
                    val displayName = obj.optString("displayName", id)
                    val desc = obj.optString("description", "")
                    val methods = obj.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                    if (id.startsWith("gemini") && methods.contains("generateContent")) {
                        val category = when {
                            id.contains("image") || id.contains("banana") -> ModelCategory.IMAGE
                            id.contains("tts") || id.contains("transcribe") || id.contains("live") -> ModelCategory.AUDIO
                            else -> ModelCategory.CHAT
                        }
                        models.add(
                            AiModel(
                                id = id,
                                displayName = displayName,
                                category = category,
                                description = desc.take(120)
                            )
                        )
                    }
                }
                Result.success(models)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun streamChat(
        apiKey: String,
        history: List<ChatMessage>,
        settings: RunSettings
    ): Flow<StreamEvent> = callbackFlow {
        if (apiKey.isBlank()) {
            trySend(StreamEvent.Error("أدخل مفتاح Gemini API من صفحة الإعدادات لبدء المحادثة."))
            close()
            return@callbackFlow
        }

        val payload = buildGeneratePayload(history, settings)
        val url = "$BASE_URL/models/${settings.modelId}:streamGenerateContent?alt=sse&key=$apiKey"
        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        val call = client.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) {
                    trySend(StreamEvent.Error("تعذر الاتصال: ${e.message}"))
                }
                close()
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    if (!res.isSuccessful) {
                        val errBody = res.body?.string().orEmpty()
                        trySend(StreamEvent.Error("خطأ API (${res.code}): ${extractError(errBody)}"))
                        close()
                        return
                    }
                    val stream = res.body?.byteStream()
                    if (stream == null) {
                        trySend(StreamEvent.Error("استجابة فارغة من الخادم."))
                        close()
                        return
                    }
                    try {
                        val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            val current = line ?: continue
                            if (!current.startsWith("data:")) continue
                            val data = current.removePrefix("data:").trim()
                            if (data.isEmpty() || data == "[DONE]") continue
                            parseSseChunk(data).forEach { trySend(it) }
                        }
                        trySend(StreamEvent.Completed)
                    } catch (e: Exception) {
                        if (!call.isCanceled()) {
                            trySend(StreamEvent.Error("انقطع البث: ${e.message}"))
                        }
                    } finally {
                        close()
                    }
                }
            }
        })

        awaitClose { call.cancel() }
    }

    suspend fun generateImage(
        apiKey: String,
        prompt: String,
        modelId: String = "gemini-nano-banana-3"
    ): Result<Pair<String?, String>> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("أدخل مفتاح Gemini API أولاً."))
        }
        try {
            val bodyJson = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                }))
                put("generationConfig", JSONObject().apply {
                    put("responseModalities", JSONArray().put("TEXT").put("IMAGE"))
                })
            }
            val url = "$BASE_URL/models/$modelId:generateContent?key=$apiKey"
            val request = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext Result.failure(IOException("خطأ (${res.code}): ${extractError(raw)}"))
                }
                val root = JSONObject(raw)
                val parts = root.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts") ?: JSONArray()

                var base64Img: String? = null
                val textBuilder = StringBuilder()
                for (i in 0 until parts.length()) {
                    val part = parts.getJSONObject(i)
                    if (part.has("text")) textBuilder.append(part.optString("text"))
                    val inlineData = part.optJSONObject("inlineData")
                    if (inlineData != null && inlineData.has("data")) {
                        base64Img = inlineData.optString("data")
                    }
                }
                Result.success(base64Img to textBuilder.toString().trim())
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun generateSpeech(
        apiKey: String,
        text: String,
        voiceName: String = "Kore",
        modelId: String = "gemini-3.8-flash-tts"
    ): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("أدخل مفتاح Gemini API أولاً."))
        }
        try {
            val bodyJson = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", text)))
                }))
                put("generationConfig", JSONObject().apply {
                    put("responseModalities", JSONArray().put("AUDIO"))
                    put("speechConfig", JSONObject().apply {
                        put("voiceConfig", JSONObject().apply {
                            put("prebuiltVoiceConfig", JSONObject().put("voiceName", voiceName))
                        })
                    })
                })
            }
            val url = "$BASE_URL/models/$modelId:generateContent?key=$apiKey"
            val request = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext Result.failure(IOException("خطأ (${res.code}): ${extractError(raw)}"))
                }
                val parts = JSONObject(raw).optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts") ?: JSONArray()

                for (i in 0 until parts.length()) {
                    val inlineData = parts.getJSONObject(i).optJSONObject("inlineData")
                    if (inlineData != null && inlineData.has("data")) {
                        return@withContext Result.success(inlineData.optString("data"))
                    }
                }
                Result.failure(IOException("لم يرجع النموذج بيانات صوتية."))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun transcribeAudio(
        apiKey: String,
        attachment: AttachmentItem,
        modelId: String = "gemini-transcribe-1"
    ): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("أدخل مفتاح Gemini API أولاً."))
        }
        try {
            val encoded = encodeAttachment(attachment)
                ?: return@withContext Result.failure(IOException("تعذر قراءة الملف الصوتي."))
            val bodyJson = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", "فرّغ هذا الملف الصوتي بدقة وبنفس اللغة المنطوقة."))
                        put(JSONObject().put("inlineData", JSONObject().apply {
                            put("mimeType", attachment.mimeType.ifBlank { "audio/mpeg" })
                            put("data", encoded)
                        }))
                    })
                }))
            }
            val url = "$BASE_URL/models/$modelId:generateContent?key=$apiKey"
            val request = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext Result.failure(IOException("خطأ (${res.code}): ${extractError(raw)}"))
                }
                val text = JSONObject(raw).optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    .orEmpty()
                Result.success(text.ifBlank { "لم يتم العثور على نص في الملف." })
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun buildGeneratePayload(history: List<ChatMessage>, settings: RunSettings): JSONObject {
        val contents = JSONArray()
        history.forEach { msg ->
            val parts = JSONArray()
            if (msg.text.isNotBlank()) {
                parts.put(JSONObject().put("text", msg.text))
            }
            msg.attachments.forEach { att ->
                val b64 = encodeAttachment(att)
                if (b64 != null) {
                    parts.put(JSONObject().put("inlineData", JSONObject().apply {
                        put("mimeType", att.mimeType.ifBlank { "application/octet-stream" })
                        put("data", b64)
                    }))
                }
            }
            if (parts.length() > 0) {
                contents.put(JSONObject().apply {
                    put("role", msg.role.apiValue)
                    put("parts", parts)
                })
            }
        }

        val genConfig = JSONObject().apply {
            put("temperature", settings.temperature.toDouble())
            put("topP", settings.topP.toDouble())
            put("topK", settings.topK)
            put("maxOutputTokens", settings.maxOutputTokens)
            if (settings.enableStructuredJson) {
                put("responseMimeType", "application/json")
                if (settings.jsonSchema.isNotBlank()) {
                    runCatching { JSONObject(settings.jsonSchema) }.getOrNull()?.let {
                        put("responseSchema", it)
                    }
                }
            }
            put("thinkingConfig", JSONObject().put("thinkingLevel", settings.thinkingLevel.apiValue))
        }

        val safetyArr = JSONArray().apply {
            settings.safetySettings.forEach { (cat, threshold) ->
                put(JSONObject().apply {
                    put("category", cat.apiValue)
                    put("threshold", threshold.apiValue)
                })
            }
        }

        val tools = JSONArray().apply {
            if (settings.enableGoogleSearch) {
                put(JSONObject().put("googleSearch", JSONObject()))
            }
            if (settings.enableCodeExecution) {
                put(JSONObject().put("codeExecution", JSONObject()))
            }
        }

        return JSONObject().apply {
            put("contents", contents)
            put("generationConfig", genConfig)
            put("safetySettings", safetyArr)
            if (settings.systemInstruction.isNotBlank()) {
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", settings.systemInstruction)))
                })
            }
            if (tools.length() > 0) {
                put("tools", tools)
            }
        }
    }

    private fun parseSseChunk(data: String): List<StreamEvent> {
        val events = mutableListOf<StreamEvent>()
        runCatching {
            val root = JSONObject(data)
            val candidate = root.optJSONArray("candidates")?.optJSONObject(0)
            val parts = candidate?.optJSONObject("content")?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.getJSONObject(i)
                    val txt = part.optString("text", "")
                    if (txt.isNotEmpty()) {
                        events.add(StreamEvent.TextDelta(txt))
                    }
                }
            }

            val groundingChunks = candidate
                ?.optJSONObject("groundingMetadata")
                ?.optJSONArray("groundingChunks")
            if (groundingChunks != null && groundingChunks.length() > 0) {
                val sources = mutableListOf<GroundingSource>()
                for (i in 0 until groundingChunks.length()) {
                    val web = groundingChunks.getJSONObject(i).optJSONObject("web") ?: continue
                    val title = web.optString("title", web.optString("uri", "مصدر"))
                    val url = web.optString("uri", "")
                    if (url.isNotBlank()) sources.add(GroundingSource(title, url))
                }
                if (sources.isNotEmpty()) events.add(StreamEvent.Sources(sources))
            }

            val usage = root.optJSONObject("usageMetadata")
            if (usage != null && usage.has("totalTokenCount")) {
                events.add(StreamEvent.Usage(usage.optInt("totalTokenCount", 0)))
            }
        }
        return events
    }

    private fun encodeAttachment(attachment: AttachmentItem): String? {
        return runCatching {
            val uri = Uri.parse(attachment.uriString)
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val bytes = stream.readBytes()
                if (bytes.size > 15 * 1024 * 1024) return null
                Base64.encodeToString(bytes, Base64.NO_WRAP)
            }
        }.getOrNull()
    }

    private fun extractError(body: String): String {
        return runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        }.getOrNull()?.ifBlank { body.take(200) } ?: body.take(200)
    }

    companion object {
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
    }
}
