package com.aistudio.mobile.data.models

import java.util.UUID

enum class ModelCategory(val labelAr: String) {
    CHAT("محادثة وتفكير"),
    IMAGE("صور"),
    AUDIO("صوت وكتابة")
}

data class AiModel(
    val id: String,
    val displayName: String,
    val category: ModelCategory = ModelCategory.CHAT,
    val description: String = "",
    val supportsThinking: Boolean = true,
    val supportsSearch: Boolean = true,
    val supportsCodeExecution: Boolean = true,
    val supportsVision: Boolean = true
)

object ModelCatalog {
    val defaultModels = listOf(
        AiModel(
            id = "gemini-helium",
            displayName = "Gemini Helium (الوكيل الافتراضي)",
            category = ModelCategory.CHAT,
            description = "النموذج الجديد للمهام الكاملة والوكلاء المتعددين والبرمجة (يحل محل Hydrogen)"
        ),
        AiModel(
            id = "gemini-4-hydrogen",
            displayName = "Gemini 4 Hydrogen",
            category = ModelCategory.CHAT,
            description = "النموذج العام السريع والمتوازن (الافتراضي)"
        ),
        AiModel(
            id = "gemini-4-carbon",
            displayName = "Gemini 4 Carbon",
            category = ModelCategory.CHAT,
            description = "أقوى نموذج للاستدلال المعقد والبرمجة"
        ),
        AiModel(
            id = "gemini-4-neon",
            displayName = "Gemini 4 Neon",
            category = ModelCategory.CHAT,
            description = "ذكاء متقدم بسرعة إنجاز عالية"
        ),
        AiModel(
            id = "gemini-3.5-flash-lite",
            displayName = "Gemini 3.5 Flash-Lite",
            category = ModelCategory.CHAT,
            description = "الأسرع والأوفر للاستخدام الكثيف"
        ),
        AiModel(
            id = "gemini-nano-banana-3",
            displayName = "Nano Banana 3",
            category = ModelCategory.IMAGE,
            description = "توليد وتعديل الصور بدقة عالية",
            supportsThinking = false,
            supportsSearch = false,
            supportsCodeExecution = false
        ),
        AiModel(
            id = "gemini-3.8-flash-tts",
            displayName = "Gemini 3.8 Flash TTS",
            category = ModelCategory.AUDIO,
            description = "تحويل النص إلى كلام طبيعي",
            supportsThinking = false,
            supportsSearch = false,
            supportsCodeExecution = false,
            supportsVision = false
        ),
        AiModel(
            id = "gemini-transcribe-1",
            displayName = "Gemini Transcribe 1",
            category = ModelCategory.AUDIO,
            description = "تحويل الملفات الصوتية إلى نص بدقة عالية",
            supportsThinking = false,
            supportsSearch = false,
            supportsCodeExecution = false,
            supportsVision = false
        )
    )
}

enum class ThinkingLevel(val apiValue: String, val labelAr: String) {
    MINIMAL("minimal", "أدنى"),
    LOW("low", "منخفض"),
    MEDIUM("medium", "متوسط"),
    HIGH("high", "عالٍ"),
    XHIGH("xhigh", "فائق")
}

enum class SafetyThreshold(val apiValue: String, val labelAr: String) {
    BLOCK_NONE("BLOCK_NONE", "بدون حظر"),
    BLOCK_ONLY_HIGH("BLOCK_ONLY_HIGH", "حظر العالي فقط"),
    BLOCK_MEDIUM_AND_ABOVE("BLOCK_MEDIUM_AND_ABOVE", "حظر المتوسط فأعلى"),
    BLOCK_LOW_AND_ABOVE("BLOCK_LOW_AND_ABOVE", "حظر صارم")
}

enum class SafetyCategory(val apiValue: String, val labelAr: String) {
    HARASSMENT("HARM_CATEGORY_HARASSMENT", "المضايقة"),
    HATE_SPEECH("HARM_CATEGORY_HATE_SPEECH", "خطاب الكراهية"),
    SEXUALLY_EXPLICIT("HARM_CATEGORY_SEXUALLY_EXPLICIT", "محتوى صريح"),
    DANGEROUS_CONTENT("HARM_CATEGORY_DANGEROUS_CONTENT", "محتوى خطير")
}

data class RunSettings(
    val modelId: String = "gemini-helium",
    val systemInstruction: String = "",
    val temperature: Float = 1.0f,
    val topP: Float = 0.95f,
    val topK: Int = 40,
    val maxOutputTokens: Int = 8192,
    val thinkingLevel: ThinkingLevel = ThinkingLevel.HIGH,
    val enableGoogleSearch: Boolean = true,
    val enableCodeExecution: Boolean = false,
    val enableStructuredJson: Boolean = false,
    val jsonSchema: String = "",
    val safetySettings: Map<SafetyCategory, SafetyThreshold> = SafetyCategory.entries.associateWith {
        SafetyThreshold.BLOCK_MEDIUM_AND_ABOVE
    }
)

data class AttachmentItem(
    val id: String = UUID.randomUUID().toString(),
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long = 0L
)

enum class MessageRole(val apiValue: String) {
    USER("user"),
    MODEL("model")
}

data class GroundingSource(
    val title: String,
    val url: String
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val sessionId: String,
    val role: MessageRole,
    val text: String,
    val attachments: List<AttachmentItem> = emptyList(),
    val timestamp: Long = System.currentTimeMillis(),
    val tokenCount: Int = 0,
    val modelId: String = "",
    val isStreaming: Boolean = false,
    val errorMessage: String? = null,
    val groundingSources: List<GroundingSource> = emptyList(),
    val imageBase64: String? = null
)

data class PromptSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "محادثة جديدة",
    val modelId: String = "gemini-helium",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val messageCount: Int = 0,
    val totalTokens: Int = 0
)

data class UserProfile(
    val displayName: String = "",
    val email: String = "",
    val photoUrl: String = "",
    val idToken: String = "",
    val isSignedIn: Boolean = false
)

sealed class StreamEvent {
    data class TextDelta(val delta: String) : StreamEvent()
    data class Sources(val sources: List<GroundingSource>) : StreamEvent()
    data class Usage(val totalTokens: Int) : StreamEvent()
    data class Error(val message: String) : StreamEvent()
    data object Completed : StreamEvent()
}
