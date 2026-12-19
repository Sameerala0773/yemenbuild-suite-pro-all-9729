package com.aistudio.mobile.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.aistudio.mobile.MainActivity
import com.aistudio.mobile.data.local.ChatDatabase
import com.aistudio.mobile.data.local.MessageEntity
import com.aistudio.mobile.data.local.PreferencesManager
import com.aistudio.mobile.data.local.SessionEntity
import com.aistudio.mobile.data.models.StreamEvent
import com.aistudio.mobile.data.remote.GeminiApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID

class HeliumBackgroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val goal = intent?.getStringExtra(EXTRA_TASK_GOAL).orEmpty().trim()
        if (goal.isEmpty()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        startForeground(NOTIF_ID_RUNNING, buildNotification("Helium يعمل في الخلفية", "جاري تنفيذ: ${goal.take(60)}"))

        scope.launch {
            val prefs = PreferencesManager(this@HeliumBackgroundService)
            val apiKey = prefs.apiKey
            val dao = ChatDatabase.getInstance(this@HeliumBackgroundService).chatDao()
            val apiClient = GeminiApiClient(this@HeliumBackgroundService)
            val helium = HeliumTaskService(apiClient)

            val sessionId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            val accumulated = StringBuilder()
            var errorMsg: String? = null
            var tokens = 0

            helium.executeTask(apiKey = apiKey, sessionId = sessionId, taskGoal = goal).collect { ev ->
                when (ev) {
                    is StreamEvent.TextDelta -> accumulated.append(ev.delta)
                    is StreamEvent.Usage -> tokens = ev.totalTokens
                    is StreamEvent.Error -> errorMsg = ev.message
                    else -> Unit
                }
            }

            val finalText = errorMsg ?: accumulated.toString().ifBlank { "اكتملت المهمة بدون نص إضافي." }
            dao.upsertSession(
                SessionEntity(
                    id = sessionId,
                    title = "مهمة Helium: ${goal.take(28)}",
                    modelId = HeliumTaskService.HELIUM_MODEL_ID,
                    createdAt = now,
                    updatedAt = System.currentTimeMillis(),
                    messageCount = 2,
                    totalTokens = tokens
                )
            )
            dao.upsertMessage(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = sessionId,
                    role = "user",
                    text = goal,
                    attachmentsJson = "[]",
                    timestamp = now,
                    tokenCount = 0,
                    modelId = HeliumTaskService.HELIUM_MODEL_ID,
                    errorMessage = null,
                    sourcesJson = "[]",
                    imageBase64 = null
                )
            )
            dao.upsertMessage(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = sessionId,
                    role = "model",
                    text = finalText,
                    attachmentsJson = "[]",
                    timestamp = System.currentTimeMillis(),
                    tokenCount = tokens,
                    modelId = HeliumTaskService.HELIUM_MODEL_ID,
                    errorMessage = errorMsg,
                    sourcesJson = "[]",
                    imageBase64 = null
                )
            )

            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val title = if (errorMsg == null) "اكتملت مهمة Helium" else "تعذرت مهمة Helium"
            nm.notify(NOTIF_ID_DONE, buildNotification(title, finalText.take(100)))

            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "مهام Helium الخلفية",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, body: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "helium_tasks_channel"
        const val EXTRA_TASK_GOAL = "extra_task_goal"
        private const val NOTIF_ID_RUNNING = 9101
        private const val NOTIF_ID_DONE = 9102

        fun start(context: Context, goal: String) {
            val intent = Intent(context, HeliumBackgroundService::class.java).apply {
                putExtra(EXTRA_TASK_GOAL, goal)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
