package com.aistudio.mobile.service

import com.aistudio.mobile.data.models.ChatMessage
import com.aistudio.mobile.data.models.MessageRole
import com.aistudio.mobile.data.models.RunSettings
import com.aistudio.mobile.data.models.StreamEvent
import com.aistudio.mobile.data.models.ThinkingLevel
import com.aistudio.mobile.data.remote.GeminiApiClient
import kotlinx.coroutines.flow.Flow

/**
 * Helium Task Service:
 * Uses Google's `gemini-helium` model (default: ThinkingLevel.HIGH) with
 * Google Search Grounding + Code Execution to plan and complete multi-step tasks.
 */
class HeliumTaskService(private val apiClient: GeminiApiClient) {

    fun executeTask(
        apiKey: String,
        sessionId: String,
        taskGoal: String,
        thinkingLevel: ThinkingLevel = ThinkingLevel.HIGH,
        enableSearch: Boolean = true,
        enableCodeExecution: Boolean = true
    ): Flow<StreamEvent> {
        val heliumSettings = RunSettings(
            modelId = HELIUM_MODEL_ID,
            systemInstruction = HELIUM_SYSTEM_PROMPT,
            temperature = 1.0f,
            topP = 0.95f,
            topK = 40,
            maxOutputTokens = 65536,
            thinkingLevel = thinkingLevel,
            enableGoogleSearch = enableSearch,
            enableCodeExecution = enableCodeExecution,
            enableStructuredJson = false
        )

        val userMsg = ChatMessage(
            sessionId = sessionId,
            role = MessageRole.USER,
            text = taskGoal.trim(),
            modelId = HELIUM_MODEL_ID
        )

        return apiClient.streamChat(
            apiKey = apiKey,
            history = listOf(userMsg),
            settings = heliumSettings
        )
    }

    companion object {
        const val HELIUM_MODEL_ID = "gemini-helium"
        const val HELIUM_SYSTEM_PROMPT =
            "أنت وكيل Helium الذكي داخل تطبيق AIStudioMobile. نفّذ المهمة المطلوبة كاملة خطوة بخطوة بدقة واحترافية، استخدم البحث أو تنفيذ الأكواد عند الحاجة، وقدّم مخرجات جاهزة للاستخدام المباشر."
    }
}
