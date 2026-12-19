package com.aistudio.mobile.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.aistudio.mobile.data.models.RunSettings
import com.aistudio.mobile.data.models.SafetyCategory
import com.aistudio.mobile.data.models.SafetyThreshold
import com.aistudio.mobile.data.models.ThinkingLevel
import com.aistudio.mobile.data.models.UserProfile
import com.aistudio.mobile.data.sync.SyncConfig
import com.suite.shareddb.DatabaseSyncProvider

class PreferencesManager(context: Context) {

    private val prefs: SharedPreferences = run {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "ai_studio_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    var apiKey: String
        get() = prefs.getString(KEY_API_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_API_KEY, value.trim()).apply()

    var webClientId: String
        get() = prefs.getString(KEY_WEB_CLIENT_ID, "") ?: ""
        set(value) = prefs.edit().putString(KEY_WEB_CLIENT_ID, value.trim()).apply()

    var darkTheme: Boolean
        get() = prefs.getBoolean(KEY_DARK_THEME, true)
        set(value) = prefs.edit().putBoolean(KEY_DARK_THEME, value).apply()

    fun saveUserProfile(profile: UserProfile) {
        prefs.edit()
            .putString(KEY_USER_NAME, profile.displayName)
            .putString(KEY_USER_EMAIL, profile.email)
            .putString(KEY_USER_PHOTO, profile.photoUrl)
            .putString(KEY_USER_TOKEN, profile.idToken)
            .putBoolean(KEY_USER_SIGNED_IN, profile.isSignedIn)
            .apply()
    }

    fun getUserProfile(): UserProfile {
        return UserProfile(
            displayName = prefs.getString(KEY_USER_NAME, "") ?: "",
            email = prefs.getString(KEY_USER_EMAIL, "") ?: "",
            photoUrl = prefs.getString(KEY_USER_PHOTO, "") ?: "",
            idToken = prefs.getString(KEY_USER_TOKEN, "") ?: "",
            isSignedIn = prefs.getBoolean(KEY_USER_SIGNED_IN, false)
        )
    }

    fun clearUserProfile() {
        prefs.edit()
            .remove(KEY_USER_NAME)
            .remove(KEY_USER_EMAIL)
            .remove(KEY_USER_PHOTO)
            .remove(KEY_USER_TOKEN)
            .putBoolean(KEY_USER_SIGNED_IN, false)
            .apply()
    }

    fun saveRunSettings(settings: RunSettings) {
        val editor = prefs.edit()
            .putString(KEY_MODEL_ID, settings.modelId)
            .putString(KEY_SYSTEM_INSTRUCTION, settings.systemInstruction)
            .putFloat(KEY_TEMP, settings.temperature)
            .putFloat(KEY_TOP_P, settings.topP)
            .putInt(KEY_TOP_K, settings.topK)
            .putInt(KEY_MAX_TOKENS, settings.maxOutputTokens)
            .putString(KEY_THINKING, settings.thinkingLevel.name)
            .putBoolean(KEY_SEARCH, settings.enableGoogleSearch)
            .putBoolean(KEY_CODE_EXEC, settings.enableCodeExecution)
            .putBoolean(KEY_STRUCTURED, settings.enableStructuredJson)
            .putString(KEY_JSON_SCHEMA, settings.jsonSchema)

        settings.safetySettings.forEach { (cat, threshold) ->
            editor.putString("safety_${cat.name}", threshold.name)
        }
        editor.apply()
    }

    fun getRunSettings(): RunSettings {
        val thinking = prefs.getString(KEY_THINKING, ThinkingLevel.HIGH.name)
            ?.let { runCatching { ThinkingLevel.valueOf(it) }.getOrNull() }
            ?: ThinkingLevel.HIGH

        val safetyMap = SafetyCategory.entries.associateWith { cat ->
            val raw = prefs.getString("safety_${cat.name}", SafetyThreshold.BLOCK_MEDIUM_AND_ABOVE.name)
            raw?.let { runCatching { SafetyThreshold.valueOf(it) }.getOrNull() }
                ?: SafetyThreshold.BLOCK_MEDIUM_AND_ABOVE
        }

        return RunSettings(
            modelId = prefs.getString(KEY_MODEL_ID, "gemini-helium") ?: "gemini-helium",
            systemInstruction = prefs.getString(KEY_SYSTEM_INSTRUCTION, "") ?: "",
            temperature = prefs.getFloat(KEY_TEMP, 1.0f),
            topP = prefs.getFloat(KEY_TOP_P, 0.95f),
            topK = prefs.getInt(KEY_TOP_K, 40),
            maxOutputTokens = prefs.getInt(KEY_MAX_TOKENS, 8192),
            thinkingLevel = thinking,
            enableGoogleSearch = prefs.getBoolean(KEY_SEARCH, true),
            enableCodeExecution = prefs.getBoolean(KEY_CODE_EXEC, false),
            enableStructuredJson = prefs.getBoolean(KEY_STRUCTURED, false),
            jsonSchema = prefs.getString(KEY_JSON_SCHEMA, "") ?: "",
            safetySettings = safetyMap
        )
    }


    fun saveSyncConfig(config: SyncConfig) {
        prefs.edit()
            .putString(KEY_SYNC_PROVIDER, config.provider.name)
            .putString(KEY_FIREBASE_PROJECT_ID, config.firebaseProjectId.trim())
            .putString(KEY_FIREBASE_API_KEY, config.firebaseApiKey.trim())
            .putString(KEY_SUPABASE_URL, config.supabaseUrl.trim())
            .putString(KEY_SUPABASE_ANON_KEY, config.supabaseAnonKey.trim())
            .putString(KEY_APPS_SCRIPT_URL, config.appsScriptUrl.trim())
            .apply()
    }

    fun getSyncConfig(): SyncConfig {
        val provider = prefs.getString(KEY_SYNC_PROVIDER, DatabaseSyncProvider.LOCAL_ROOM.name)
            ?.let { runCatching { DatabaseSyncProvider.valueOf(it) }.getOrNull() }
            ?: DatabaseSyncProvider.LOCAL_ROOM
        return SyncConfig(
            provider = provider,
            firebaseProjectId = prefs.getString(KEY_FIREBASE_PROJECT_ID, "") ?: "",
            firebaseApiKey = prefs.getString(KEY_FIREBASE_API_KEY, "") ?: "",
            firebaseIdToken = prefs.getString(KEY_USER_TOKEN, "") ?: "",
            supabaseUrl = prefs.getString(KEY_SUPABASE_URL, "") ?: "",
            supabaseAnonKey = prefs.getString(KEY_SUPABASE_ANON_KEY, "") ?: "",
            appsScriptUrl = prefs.getString(KEY_APPS_SCRIPT_URL, "") ?: ""
        )
    }

    companion object {
        private const val KEY_API_KEY = "api_key"
        private const val KEY_WEB_CLIENT_ID = "web_client_id"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_USER_EMAIL = "user_email"
        private const val KEY_USER_PHOTO = "user_photo"
        private const val KEY_USER_TOKEN = "user_token"
        private const val KEY_USER_SIGNED_IN = "user_signed_in"
        private const val KEY_MODEL_ID = "model_id"
        private const val KEY_SYSTEM_INSTRUCTION = "system_instruction"
        private const val KEY_TEMP = "temperature"
        private const val KEY_TOP_P = "top_p"
        private const val KEY_TOP_K = "top_k"
        private const val KEY_MAX_TOKENS = "max_output_tokens"
        private const val KEY_THINKING = "thinking_level"
        private const val KEY_SEARCH = "enable_google_search"
        private const val KEY_CODE_EXEC = "enable_code_execution"
        private const val KEY_STRUCTURED = "enable_structured_json"
        private const val KEY_JSON_SCHEMA = "json_schema"
        private const val KEY_SYNC_PROVIDER = "sync_provider"
        private const val KEY_FIREBASE_PROJECT_ID = "firebase_project_id"
        private const val KEY_FIREBASE_API_KEY = "firebase_api_key"
        private const val KEY_SUPABASE_URL = "supabase_url"
        private const val KEY_SUPABASE_ANON_KEY = "supabase_anon_key"
        private const val KEY_APPS_SCRIPT_URL = "apps_script_url"
    }
}
