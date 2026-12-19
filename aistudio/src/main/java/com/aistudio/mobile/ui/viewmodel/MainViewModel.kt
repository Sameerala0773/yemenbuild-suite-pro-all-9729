package com.aistudio.mobile.ui.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aistudio.mobile.auth.GoogleAuthManager
import com.aistudio.mobile.data.local.ChatDatabase
import com.aistudio.mobile.data.local.EntityMappers.toEntity
import com.aistudio.mobile.data.local.EntityMappers.toModel
import com.aistudio.mobile.data.local.JsonExporter
import com.aistudio.mobile.data.local.PreferencesManager
import com.aistudio.mobile.data.local.UsageLogEntity
import com.aistudio.mobile.data.sync.CloudSyncManager
import com.aistudio.mobile.data.sync.SyncConfig
import android.content.Intent
import com.aistudio.mobile.data.local.PromptTemplateEntity
import com.aistudio.mobile.data.models.PromptLibraryDefaults
import com.aistudio.mobile.service.HeliumTaskService
import com.aistudio.mobile.service.ProjectBuilderService
import java.io.File
import java.util.UUID
import com.aistudio.mobile.data.models.AiModel
import com.aistudio.mobile.data.models.AttachmentItem
import com.aistudio.mobile.data.models.ChatMessage
import com.aistudio.mobile.data.models.MessageRole
import com.aistudio.mobile.data.models.ModelCatalog
import com.aistudio.mobile.data.models.PromptSession
import com.aistudio.mobile.data.models.RunSettings
import com.aistudio.mobile.data.models.StreamEvent
import com.aistudio.mobile.data.models.UserProfile
import com.aistudio.mobile.data.remote.GeminiApiClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SuperToolsState(
    val isBuildingProject: Boolean = false,
    val lastProjectZip: File? = null,
    val lastProjectStatus: String? = null
)

data class MediaStudioState(
    val isLoading: Boolean = false,
    val generatedImageBase64: String? = null,
    val generatedImageText: String = "",
    val ttsAudioBase64: String? = null,
    val transcriptText: String = "",
    val statusMessage: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = PreferencesManager(application)
    private val dao = ChatDatabase.getInstance(application).chatDao()
    private val apiClient = GeminiApiClient(application)
    private val cloudSync = CloudSyncManager(dao)
    private val heliumService = HeliumTaskService(apiClient)
    private val projectBuilder = ProjectBuilderService(application, apiClient)

    private val _apiKey = MutableStateFlow(prefs.apiKey)
    val apiKey: StateFlow<String> = _apiKey.asStateFlow()

    private val _webClientId = MutableStateFlow(prefs.webClientId)
    val webClientId: StateFlow<String> = _webClientId.asStateFlow()

    private val _darkTheme = MutableStateFlow(prefs.darkTheme)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    private val _userProfile = MutableStateFlow(prefs.getUserProfile())
    val userProfile: StateFlow<UserProfile> = _userProfile.asStateFlow()

    private val _runSettings = MutableStateFlow(prefs.getRunSettings())
    val runSettings: StateFlow<RunSettings> = _runSettings.asStateFlow()

    private val _models = MutableStateFlow(ModelCatalog.defaultModels)
    val models: StateFlow<List<AiModel>> = _models.asStateFlow()

    private val _currentSession = MutableStateFlow(PromptSession(modelId = prefs.getRunSettings().modelId))
    val currentSession: StateFlow<PromptSession> = _currentSession.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _pendingAttachments = MutableStateFlow<List<AttachmentItem>>(emptyList())
    val pendingAttachments: StateFlow<List<AttachmentItem>> = _pendingAttachments.asStateFlow()

    private val _isStreaming = MutableStateFlow(false)
    val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _syncConfig = MutableStateFlow(prefs.getSyncConfig())
    val syncConfig: StateFlow<SyncConfig> = _syncConfig.asStateFlow()

    private val _superToolsState = MutableStateFlow(SuperToolsState())
    val superToolsState: StateFlow<SuperToolsState> = _superToolsState.asStateFlow()

    private val _promptTemplates = MutableStateFlow<List<PromptTemplateEntity>>(PromptLibraryDefaults.starterTemplates)
    val promptTemplates: StateFlow<List<PromptTemplateEntity>> = _promptTemplates.asStateFlow()

    init {
        viewModelScope.launch {
            val saved = dao.getAllTemplatesOnce()
            if (saved.isEmpty()) {
                PromptLibraryDefaults.starterTemplates.forEach { dao.upsertTemplate(it) }
                _promptTemplates.value = PromptLibraryDefaults.starterTemplates
            } else {
                _promptTemplates.value = saved
            }
        }
    }

    private val _mediaState = MutableStateFlow(MediaStudioState())
    val mediaState: StateFlow<MediaStudioState> = _mediaState.asStateFlow()

    val sessions: StateFlow<List<PromptSession>> = dao.observeSessions()
        .map { list -> list.map { it.toModel() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var streamJob: Job? = null

    fun updateSyncConfig(config: SyncConfig) {
        prefs.saveSyncConfig(config)
        _syncConfig.value = config.copy(firebaseIdToken = _userProfile.value.idToken)
        _bannerMessage.value = "تم حفظ إعدادات قاعدة البيانات (${config.provider.labelAr})."
    }

    fun runCloudSync() {
        viewModelScope.launch {
            val active = _syncConfig.value.copy(firebaseIdToken = _userProfile.value.idToken)
            val result = cloudSync.syncSessions(active)
            _bannerMessage.value = result.message
        }
    }

    suspend fun exportFullDatabaseBackup(): String {
        return cloudSync.exportFullBackupJson()
    }

    fun runHeliumFullTask(goal: String) {
        val trimmed = goal.trim()
        if (trimmed.isEmpty()) return
        _runSettings.update {
            it.copy(
                modelId = HeliumTaskService.HELIUM_MODEL_ID,
                thinkingLevel = com.aistudio.mobile.data.models.ThinkingLevel.HIGH,
                enableGoogleSearch = true,
                enableCodeExecution = true,
                systemInstruction = HeliumTaskService.HELIUM_SYSTEM_PROMPT
            )
        }
        prefs.saveRunSettings(_runSettings.value)
        sendMessage(trimmed)
        _bannerMessage.value = "تم تشغيل خدمة Helium لتنفيذ المهمة بالكامل."
    }

    fun addPromptTemplate(title: String, content: String) {
        viewModelScope.launch {
            val item = PromptTemplateEntity(
                id = UUID.randomUUID().toString(),
                title = title.trim(),
                content = content.trim(),
                modelId = _runSettings.value.modelId,
                createdAt = System.currentTimeMillis()
            )
            dao.upsertTemplate(item)
            _promptTemplates.value = dao.getAllTemplatesOnce()
            _bannerMessage.value = "تم حفظ القالب في مكتبة الأوامر."
        }
    }

    fun generateProjectZip(projectName: String, idea: String) {
        if (idea.isBlank()) {
            _superToolsState.update { it.copy(lastProjectStatus = "اكتب وصف فكرة التطبيق أولاً.") }
            return
        }
        _superToolsState.update { it.copy(isBuildingProject = true, lastProjectStatus = "جاري توليد الملفات وحزم ZIP...") }
        viewModelScope.launch {
            projectBuilder.generateAndroidProjectZip(
                apiKey = _apiKey.value,
                sessionId = _currentSession.value.id,
                projectName = projectName,
                ideaDescription = idea
            ).onSuccess { result ->
                _superToolsState.update {
                    it.copy(
                        isBuildingProject = false,
                        lastProjectZip = result.zipFile,
                        lastProjectStatus = "تم إنشاء ${result.zipFile.name} (${result.fileCount} ملفات) — ${result.summary}"
                    )
                }
            }.onFailure { err ->
                _superToolsState.update {
                    it.copy(
                        isBuildingProject = false,
                        lastProjectStatus = err.message ?: "تعذر إنشاء المشروع."
                    )
                }
            }
        }
    }

    fun createShareZipIntent(zipFile: File): Intent = projectBuilder.buildShareZipIntent(zipFile)

    fun clearBanner() {
        _bannerMessage.value = null
    }

    fun updateApiKey(key: String) {
        prefs.apiKey = key
        _apiKey.value = key.trim()
        _bannerMessage.value = "تم حفظ مفتاح API بأمان."
    }

    fun updateWebClientId(clientId: String) {
        prefs.webClientId = clientId
        _webClientId.value = clientId.trim()
        _bannerMessage.value = "تم حفظ Web Client ID."
    }

    fun toggleDarkTheme(enabled: Boolean) {
        prefs.darkTheme = enabled
        _darkTheme.value = enabled
    }

    fun updateRunSettings(updated: RunSettings) {
        _runSettings.value = updated
        prefs.saveRunSettings(updated)
    }

    fun refreshModels() {
        viewModelScope.launch {
            val result = apiClient.fetchAvailableModels(_apiKey.value)
            result.onSuccess { fetched ->
                if (fetched.isNotEmpty()) {
                    _models.value = (ModelCatalog.defaultModels + fetched).distinctBy { it.id }
                    _bannerMessage.value = "تم تحديث قائمة النماذج (${_models.value.size} نموذج)."
                } else {
                    _bannerMessage.value = "لم يتم العثور على نماذج إضافية."
                }
            }.onFailure { err ->
                _bannerMessage.value = err.message ?: "تعذر تحديث النماذج."
            }
        }
    }

    fun signInWithGoogle(activityContext: Context) {
        viewModelScope.launch {
            val authManager = GoogleAuthManager(activityContext)
            authManager.signInWithGoogle(_webClientId.value)
                .onSuccess { profile ->
                    prefs.saveUserProfile(profile)
                    _userProfile.value = profile
                    _bannerMessage.value = "تم تسجيل الدخول بحساب ${profile.email}"
                }
                .onFailure { err ->
                    _bannerMessage.value = err.message ?: "تعذر تسجيل الدخول عبر قوقل."
                }
        }
    }

    fun signOutGoogle(activityContext: Context) {
        viewModelScope.launch {
            GoogleAuthManager(activityContext).signOut()
            prefs.clearUserProfile()
            _userProfile.value = UserProfile()
            _bannerMessage.value = "تم تسجيل الخروج من حساب قوقل."
        }
    }

    fun addAttachment(item: AttachmentItem) {
        _pendingAttachments.update { it + item }
    }

    fun removeAttachment(id: String) {
        _pendingAttachments.update { list -> list.filterNot { it.id == id } }
    }

    fun startNewSession() {
        stopStreaming()
        _currentSession.value = PromptSession(modelId = _runSettings.value.modelId)
        _messages.value = emptyList()
        _pendingAttachments.value = emptyList()
    }

    fun openSession(session: PromptSession) {
        stopStreaming()
        viewModelScope.launch {
            val loaded = dao.getMessagesForSession(session.id).map { it.toModel() }
            _currentSession.value = session
            _messages.value = loaded
            _runSettings.update { it.copy(modelId = session.modelId) }
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            dao.deleteSession(sessionId)
            if (_currentSession.value.id == sessionId) {
                startNewSession()
            }
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            dao.clearAllSessions()
            startNewSession()
            _bannerMessage.value = "تم مسح جميع المحادثات المحفوظة."
        }
    }

    suspend fun exportSessionJson(session: PromptSession): String {
        val msgs = dao.getMessagesForSession(session.id).map { it.toModel() }
        return JsonExporter.exportSession(session, msgs)
    }

    fun stopStreaming() {
        streamJob?.cancel()
        streamJob = null
        _isStreaming.value = false
        _messages.update { list ->
            list.map { if (it.isStreaming) it.copy(isStreaming = false) else it }
        }
    }

    fun sendMessage(promptText: String) {
        val trimmed = promptText.trim()
        val attachments = _pendingAttachments.value
        if (trimmed.isEmpty() && attachments.isEmpty()) return

        stopStreaming()
        val settings = _runSettings.value
        val activeSession = _currentSession.value.let { s ->
            if (_messages.value.isEmpty() && trimmed.isNotEmpty()) {
                s.copy(
                    title = trimmed.take(40),
                    modelId = settings.modelId,
                    updatedAt = System.currentTimeMillis()
                )
            } else {
                s.copy(modelId = settings.modelId, updatedAt = System.currentTimeMillis())
            }
        }
        _currentSession.value = activeSession

        val userMessage = ChatMessage(
            sessionId = activeSession.id,
            role = MessageRole.USER,
            text = trimmed,
            attachments = attachments,
            modelId = settings.modelId
        )
        val assistantMessage = ChatMessage(
            sessionId = activeSession.id,
            role = MessageRole.MODEL,
            text = "",
            modelId = settings.modelId,
            isStreaming = true
        )

        val historyToSend = _messages.value + userMessage
        _messages.value = historyToSend + assistantMessage
        _pendingAttachments.value = emptyList()
        _isStreaming.value = true

        viewModelScope.launch {
            dao.upsertSession(activeSession.copy(messageCount = historyToSend.size).toEntity())
            dao.upsertMessage(userMessage.toEntity())
        }

        streamJob = viewModelScope.launch {
            var accumulated = ""
            var latestTokens = 0
            val collectedSources = mutableListOf<com.aistudio.mobile.data.models.GroundingSource>()
            var errorMsg: String? = null

            apiClient.streamChat(_apiKey.value, historyToSend, settings).collect { event ->
                when (event) {
                    is StreamEvent.TextDelta -> {
                        accumulated += event.delta
                        _messages.update { list ->
                            list.map {
                                if (it.id == assistantMessage.id) it.copy(text = accumulated) else it
                            }
                        }
                    }
                    is StreamEvent.Sources -> {
                        collectedSources.addAll(event.sources)
                        val distinct = collectedSources.distinctBy { it.url }
                        _messages.update { list ->
                            list.map {
                                if (it.id == assistantMessage.id) it.copy(groundingSources = distinct) else it
                            }
                        }
                    }
                    is StreamEvent.Usage -> {
                        latestTokens = event.totalTokens
                    }
                    is StreamEvent.Error -> {
                        errorMsg = event.message
                    }
                    StreamEvent.Completed -> Unit
                }
            }

            val finalAssistant = assistantMessage.copy(
                text = accumulated,
                tokenCount = latestTokens,
                isStreaming = false,
                errorMessage = errorMsg,
                groundingSources = collectedSources.distinctBy { it.url }
            )
            _messages.update { list ->
                list.map { if (it.id == assistantMessage.id) finalAssistant else it }
            }
            _isStreaming.value = false

            val updatedSession = activeSession.copy(
                updatedAt = System.currentTimeMillis(),
                messageCount = _messages.value.size,
                totalTokens = maxOf(activeSession.totalTokens, latestTokens)
            )
            _currentSession.value = updatedSession
            dao.upsertSession(updatedSession.toEntity())
            dao.upsertMessage(finalAssistant.toEntity())
            if (latestTokens > 0) {
                dao.upsertUsageLog(
                    UsageLogEntity(
                        id = "${activeSession.id}_${System.currentTimeMillis()}",
                        sessionId = activeSession.id,
                        modelId = settings.modelId,
                        tokensUsed = latestTokens,
                        timestamp = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    fun generateImage(prompt: String) {
        if (prompt.isBlank()) return
        _mediaState.update { it.copy(isLoading = true, statusMessage = null) }
        viewModelScope.launch {
            apiClient.generateImage(_apiKey.value, prompt.trim())
                .onSuccess { (b64, text) ->
                    _mediaState.update {
                        it.copy(
                            isLoading = false,
                            generatedImageBase64 = b64,
                            generatedImageText = text,
                            statusMessage = if (b64 != null) "تم توليد الصورة بنجاح." else "لم يتم إرجاع صورة."
                        )
                    }
                }
                .onFailure { err ->
                    _mediaState.update {
                        it.copy(isLoading = false, statusMessage = err.message ?: "تعذر توليد الصورة.")
                    }
                }
        }
    }

    fun generateSpeech(text: String, voiceName: String) {
        if (text.isBlank()) return
        _mediaState.update { it.copy(isLoading = true, statusMessage = null) }
        viewModelScope.launch {
            apiClient.generateSpeech(_apiKey.value, text.trim(), voiceName)
                .onSuccess { b64 ->
                    _mediaState.update {
                        it.copy(
                            isLoading = false,
                            ttsAudioBase64 = b64,
                            statusMessage = "تم تحويل النص إلى صوت بنجاح."
                        )
                    }
                }
                .onFailure { err ->
                    _mediaState.update {
                        it.copy(isLoading = false, statusMessage = err.message ?: "تعذر تحويل النص إلى صوت.")
                    }
                }
        }
    }

    fun transcribeAudio(attachment: AttachmentItem) {
        _mediaState.update { it.copy(isLoading = true, statusMessage = null) }
        viewModelScope.launch {
            apiClient.transcribeAudio(_apiKey.value, attachment)
                .onSuccess { text ->
                    _mediaState.update {
                        it.copy(
                            isLoading = false,
                            transcriptText = text,
                            statusMessage = "تم تفريغ الملف الصوتي."
                        )
                    }
                }
                .onFailure { err ->
                    _mediaState.update {
                        it.copy(isLoading = false, statusMessage = err.message ?: "تعذر تفريغ الملف الصوتي.")
                    }
                }
        }
    }
}
