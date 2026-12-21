package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AiEngineMode
import com.example.data.model.AiSettings
import com.example.data.model.AspectRatioOption
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.studioDataStore: DataStore<Preferences> by preferencesDataStore(name = "myarecap_settings")

class SettingsDataStore(private val context: Context) {
    private object Keys {
        val AI_MODE = stringPreferencesKey("ai_mode")
        val LOCAL_SERVER_URL = stringPreferencesKey("local_server_url")
        val LOCAL_MODEL_NAME = stringPreferencesKey("local_model_name")
        val ONE_TAP_AUTO = booleanPreferencesKey("one_tap_auto")
        val AUTO_GENERATE_VOICE = booleanPreferencesKey("auto_generate_voice")
        val DEFAULT_WATERMARK = stringPreferencesKey("default_watermark")
        val DEFAULT_ASPECT = stringPreferencesKey("default_aspect")
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
    }

    val settingsFlow: Flow<AiSettings> = context.studioDataStore.data.map { prefs ->
        val rawUrl = prefs[Keys.LOCAL_SERVER_URL] ?: "http://192.168.1.10:11434/v1"
        val isValidLocalUrl = rawUrl.trim().let { it.startsWith("http://") || it.startsWith("https://") }
        val storedMode = prefs[Keys.AI_MODE]?.let { name ->
            AiEngineMode.entries.find { it.name == name }
        } ?: AiEngineMode.FREE_CLOUD
        // Auto-recover upgrading installs that saved an invalid Local Server host (e.g. "chatgpt")
        val mode = if (storedMode == AiEngineMode.LOCAL_LAN_LLM && !isValidLocalUrl) {
            AiEngineMode.FREE_CLOUD
        } else {
            storedMode
        }
        val safeUrl = if (isValidLocalUrl) rawUrl else "http://192.168.1.10:11434/v1"
        val aspect = prefs[Keys.DEFAULT_ASPECT]?.let { name ->
            AspectRatioOption.entries.find { it.name == name }
        } ?: AspectRatioOption.RATIO_9_16
        AiSettings(
            mode = mode,
            localServerUrl = safeUrl,
            localModelName = prefs[Keys.LOCAL_MODEL_NAME] ?: "qwen2.5:7b",
            oneTapAuto = prefs[Keys.ONE_TAP_AUTO] ?: true,
            autoGenerateVoice = prefs[Keys.AUTO_GENERATE_VOICE] ?: true,
            defaultWatermark = prefs[Keys.DEFAULT_WATERMARK] ?: "@MyaRecap",
            defaultAspectRatio = aspect,
            geminiApiKey = prefs[Keys.GEMINI_API_KEY] ?: ""
        )
    }

    suspend fun updateSettings(settings: AiSettings) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.AI_MODE] = settings.mode.name
            prefs[Keys.LOCAL_SERVER_URL] = settings.localServerUrl
            prefs[Keys.LOCAL_MODEL_NAME] = settings.localModelName
            prefs[Keys.ONE_TAP_AUTO] = settings.oneTapAuto
            prefs[Keys.AUTO_GENERATE_VOICE] = settings.autoGenerateVoice
            prefs[Keys.DEFAULT_WATERMARK] = settings.defaultWatermark
            prefs[Keys.DEFAULT_ASPECT] = settings.defaultAspectRatio.name
            prefs[Keys.GEMINI_API_KEY] = settings.geminiApiKey
        }
    }
}
