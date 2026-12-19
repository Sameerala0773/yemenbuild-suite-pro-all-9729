package com.aistudio.mobile.service

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.aistudio.mobile.data.models.StreamEvent
import com.aistudio.mobile.data.remote.GeminiApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class GeneratedProjectResult(
    val projectName: String,
    val zipFile: File,
    val fileCount: Int,
    val summary: String
)

class ProjectBuilderService(
    private val context: Context,
    private val apiClient: GeminiApiClient
) {
    private val helium = HeliumTaskService(apiClient)

    suspend fun generateAndroidProjectZip(
        apiKey: String,
        sessionId: String,
        projectName: String,
        ideaDescription: String
    ): Result<GeneratedProjectResult> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("أدخل مفتاح Gemini API في الإعدادات أولاً."))
        }
        val cleanName = projectName.trim().ifBlank { "MyGeneratedApp" }
            .replace(Regex("[^A-Za-z0-9_-]"), "_")

        val prompt = """
        أنشئ هيكل مشروع أندرويد Kotlin/Gradle متكامل باسم "$cleanName" للفكرة التالية:
        $ideaDescription

        أرجع الرد بصيغة JSON فقط بهذا الشكل بدون أي نص خارجي:
        {
          "summary": "ملخص قصير للمشروع بالعربية",
          "files": [
            {"path": "README.md", "content": "..."},
            {"path": "settings.gradle.kts", "content": "..."},
            {"path": "build.gradle.kts", "content": "..."},
            {"path": "app/build.gradle.kts", "content": "..."},
            {"path": "app/src/main/AndroidManifest.xml", "content": "..."},
            {"path": "app/src/main/java/com/example/generated/MainActivity.kt", "content": "..."}
          ]
        }
        """.trimIndent()

        val buffer = StringBuilder()
        var errorMsg: String? = null
        helium.executeTask(
            apiKey = apiKey,
            sessionId = sessionId,
            taskGoal = prompt,
            enableSearch = false,
            enableCodeExecution = false
        ).collect { ev ->
            when (ev) {
                is StreamEvent.TextDelta -> buffer.append(ev.delta)
                is StreamEvent.Error -> errorMsg = ev.message
                else -> Unit
            }
        }

        if (errorMsg != null) {
            return@withContext Result.failure(IllegalStateException(errorMsg))
        }

        val raw = buffer.toString()
        val jsonStart = raw.indexOf('{')
        val jsonEnd = raw.lastIndexOf('}')
        if (jsonStart < 0 || jsonEnd <= jsonStart) {
            return@withContext Result.failure(IllegalStateException("لم يرجع Helium صيغة JSON صالحة لملفات المشروع."))
        }

        runCatching {
            val obj = JSONObject(raw.substring(jsonStart, jsonEnd + 1))
            val summary = obj.optString("summary", "تم إنشاء المشروع بنجاح.")
            val filesArr = obj.getJSONArray("files")

            val outDir = File(context.cacheDir, "generated_projects").apply { mkdirs() }
            val zipFile = File(outDir, "${cleanName}.zip")
            var written = 0

            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                for (i in 0 until filesArr.length()) {
                    val fObj = filesArr.getJSONObject(i)
                    val path = fObj.optString("path").trim().removePrefix("/")
                    val content = fObj.optString("content")
                    if (path.isNotBlank() && !path.contains("..")) {
                        zos.putNextEntry(ZipEntry(path))
                        zos.write(content.toByteArray(Charsets.UTF_8))
                        zos.closeEntry()
                        written++
                    }
                }
            }

            GeneratedProjectResult(
                projectName = cleanName,
                zipFile = zipFile,
                fileCount = written,
                summary = summary
            )
        }
    }

    fun buildShareZipIntent(zipFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            zipFile
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, zipFile.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
