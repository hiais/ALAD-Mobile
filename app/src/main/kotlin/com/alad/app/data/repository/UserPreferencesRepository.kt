package com.alad.app.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.alad.app.core.network.ALADWebSocketManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.abs

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "alad_settings")

class UserPreferencesRepository(private val context: Context) {

    companion object {
        val WS_URL = stringPreferencesKey("ws_url")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val MODEL_NAME = stringPreferencesKey("model_name")
        val CUSTOM_PROMPT = stringPreferencesKey("custom_prompt")
        val CAPTURE_MODE = stringPreferencesKey("capture_mode")
        val API_KEY = stringPreferencesKey("api_key")
        val SOURCE_LANG = stringPreferencesKey("source_lang")
        val TARGET_LANG = stringPreferencesKey("target_lang")
        val TARGET_DIALECT = stringPreferencesKey("target_dialect")
        val VOLUME_RATIO = floatPreferencesKey("volume_ratio") // Dubbing volume
        val IS_DUBBING_MUTED = booleanPreferencesKey("is_dubbing_muted")
        val ORIGINAL_VOLUME = floatPreferencesKey("original_volume")
        val IS_ORIGINAL_MUTED = booleanPreferencesKey("is_original_muted")
        val VOICE_PERSONA = stringPreferencesKey("voice_persona")
        val DUBBING_MODE = stringPreferencesKey("dubbing_mode")
        val SHOW_DUAL_SUBTITLES = booleanPreferencesKey("show_dual_subtitles")

        // Overlay widget toggle, position & subtitle style persistence
        val OVERLAY_ENABLED = booleanPreferencesKey("overlay_enabled")
        val OVERLAY_CTRL_X = intPreferencesKey("overlay_ctrl_x")
        val OVERLAY_CTRL_Y = intPreferencesKey("overlay_ctrl_y")
        val OVERLAY_SUB_X = intPreferencesKey("overlay_sub_x")
        val OVERLAY_SUB_Y = intPreferencesKey("overlay_sub_y")
        val OVERLAY_SUB_LAND_X = intPreferencesKey("overlay_sub_land_x")
        val OVERLAY_SUB_LAND_Y = intPreferencesKey("overlay_sub_land_y")
        val SUBTITLE_FONT_SIZE = floatPreferencesKey("subtitle_font_size")
        val SUBTITLE_BG_ALPHA = floatPreferencesKey("subtitle_bg_alpha")
        val SUBTITLE_WIDTH_DP = intPreferencesKey("subtitle_width_dp")

        // App update check persistence
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        val SKIPPED_UPDATE_TAG = stringPreferencesKey("skipped_update_tag")

        const val MODE_HYBRID = "HYBRID"               // Voice dubbing + Live subtitles
        const val MODE_AUDIO_ONLY = "AUDIO_ONLY"       // Voice dubbing only
        const val MODE_SUBTITLE_ONLY = "SUBTITLE_ONLY" // Live subtitles only (silent mode)

        const val CAPTURE_MODE_AUTO = "AUTO"                       // Prefer Shizuku, fallback to MediaProjection
        const val CAPTURE_MODE_MEDIA_PROJECTION = "MEDIA_PROJECTION" // Force MediaProjection

        const val THEME_SYSTEM = "SYSTEM"
        const val THEME_LIGHT = "LIGHT"
        const val THEME_DARK = "DARK"

        const val DEFAULT_SUBTITLE_FONT_SIZE = 15f
        const val DEFAULT_SUBTITLE_BG_ALPHA = 0.68f
        const val DEFAULT_SUBTITLE_WIDTH_DP = 330

        fun isDefaultSubtitleStyle(fontSize: Float, bgAlpha: Float, widthDp: Int): Boolean {
            return abs(fontSize - DEFAULT_SUBTITLE_FONT_SIZE) <= 0.05f &&
                abs(bgAlpha - DEFAULT_SUBTITLE_BG_ALPHA) <= 0.005f &&
                widthDp == DEFAULT_SUBTITLE_WIDTH_DP
        }

        const val VOICE_AUTO = "AUTO"

        val AVAILABLE_VOICES = listOf(
            VOICE_AUTO, // Omit prebuiltVoiceConfig -> Gemini Live Translate instant voice replication
            "Puck",     // Energetic & Friendly
            "Charon",   // Deep & Resonant
            "Aoede",    // Melodic & Warm
            "Fenrir",   // Crisp & Authoritative
            "Kore"      // Gentle & Calm
        )

        val PRESET_MODELS = listOf(
            ALADWebSocketManager.DEFAULT_MODEL,
            ALADWebSocketManager.GENERIC_LIVE_MODEL
        )
    }

    val wsUrlFlow: Flow<String> = context.dataStore.data.map { it[WS_URL] ?: "" }.distinctUntilChanged()
    val themeModeFlow: Flow<String> = context.dataStore.data.map { it[THEME_MODE] ?: THEME_SYSTEM }.distinctUntilChanged()
    val modelNameFlow: Flow<String> = context.dataStore.data.map { it[MODEL_NAME] ?: ALADWebSocketManager.DEFAULT_MODEL }.distinctUntilChanged()
    val customPromptFlow: Flow<String> = context.dataStore.data.map { it[CUSTOM_PROMPT] ?: "" }.distinctUntilChanged()
    val captureModeFlow: Flow<String> = context.dataStore.data.map { it[CAPTURE_MODE] ?: CAPTURE_MODE_AUTO }.distinctUntilChanged()
    val apiKeyFlow: Flow<String> = context.dataStore.data.map { it[API_KEY] ?: "" }.distinctUntilChanged()
    val sourceLangFlow: Flow<String> = context.dataStore.data.map { it[SOURCE_LANG] ?: "auto" }.distinctUntilChanged()
    val targetLangFlow: Flow<String> = context.dataStore.data.map { it[TARGET_LANG] ?: "zh" }.distinctUntilChanged()
    val targetDialectFlow: Flow<String> = context.dataStore.data.map { it[TARGET_DIALECT] ?: "" }.distinctUntilChanged()
    val volumeRatioFlow: Flow<Float> = context.dataStore.data.map { it[VOLUME_RATIO] ?: 1.0f }.distinctUntilChanged()
    val isDubbingMutedFlow: Flow<Boolean> = context.dataStore.data.map { it[IS_DUBBING_MUTED] ?: false }.distinctUntilChanged()
    val originalVolumeFlow: Flow<Float> = context.dataStore.data.map { it[ORIGINAL_VOLUME] ?: 0.30f }.distinctUntilChanged()
    val isOriginalMutedFlow: Flow<Boolean> = context.dataStore.data.map { it[IS_ORIGINAL_MUTED] ?: false }.distinctUntilChanged()
    val voicePersonaFlow: Flow<String> = context.dataStore.data.map { it[VOICE_PERSONA] ?: VOICE_AUTO }.distinctUntilChanged()
    val dubbingModeFlow: Flow<String> = context.dataStore.data.map { it[DUBBING_MODE] ?: MODE_HYBRID }.distinctUntilChanged()
    val showDualSubtitlesFlow: Flow<Boolean> = context.dataStore.data.map { it[SHOW_DUAL_SUBTITLES] ?: true }.distinctUntilChanged()
    val overlayEnabledFlow: Flow<Boolean> = context.dataStore.data.map { it[OVERLAY_ENABLED] ?: false }.distinctUntilChanged()
    val overlayCtrlXFlow: Flow<Int> = context.dataStore.data.map { it[OVERLAY_CTRL_X] ?: 24 }.distinctUntilChanged()
    val overlayCtrlYFlow: Flow<Int> = context.dataStore.data.map { it[OVERLAY_CTRL_Y] ?: 220 }.distinctUntilChanged()
    val overlaySubXFlow: Flow<Int> = context.dataStore.data.map { it[OVERLAY_SUB_X] ?: 0 }.distinctUntilChanged()
    val overlaySubYFlow: Flow<Int> = context.dataStore.data.map { it[OVERLAY_SUB_Y] ?: 100 }.distinctUntilChanged()
    val overlaySubLandXFlow: Flow<Int> = context.dataStore.data.map { it[OVERLAY_SUB_LAND_X] ?: 0 }.distinctUntilChanged()
    val overlaySubLandYFlow: Flow<Int> = context.dataStore.data.map { it[OVERLAY_SUB_LAND_Y] ?: 28 }.distinctUntilChanged()
    val subtitleFontSizeFlow: Flow<Float> = context.dataStore.data.map { it[SUBTITLE_FONT_SIZE] ?: DEFAULT_SUBTITLE_FONT_SIZE }.distinctUntilChanged()
    val subtitleBgAlphaFlow: Flow<Float> = context.dataStore.data.map { it[SUBTITLE_BG_ALPHA] ?: DEFAULT_SUBTITLE_BG_ALPHA }.distinctUntilChanged()
    val subtitleWidthDpFlow: Flow<Int> = context.dataStore.data.map { it[SUBTITLE_WIDTH_DP] ?: DEFAULT_SUBTITLE_WIDTH_DP }.distinctUntilChanged()
    val autoCheckUpdatesFlow: Flow<Boolean> = context.dataStore.data.map { it[AUTO_CHECK_UPDATES] ?: false }.distinctUntilChanged()
    val lastUpdateCheckMsFlow: Flow<Long> = context.dataStore.data.map { it[LAST_UPDATE_CHECK_MS] ?: 0L }.distinctUntilChanged()
    val skippedUpdateTagFlow: Flow<String> = context.dataStore.data.map { it[SKIPPED_UPDATE_TAG] ?: "" }.distinctUntilChanged()

    suspend fun updateWsUrl(url: String) { context.dataStore.edit { it[WS_URL] = url.trim() } }
    suspend fun updateThemeMode(mode: String) { context.dataStore.edit { it[THEME_MODE] = mode } }
    suspend fun updateModelName(model: String) { context.dataStore.edit { it[MODEL_NAME] = model.trim() } }
    suspend fun updateCustomPrompt(prompt: String) { context.dataStore.edit { it[CUSTOM_PROMPT] = prompt } }
    suspend fun updateCaptureMode(mode: String) { context.dataStore.edit { it[CAPTURE_MODE] = mode } }
    suspend fun updateApiKey(key: String) { context.dataStore.edit { it[API_KEY] = key.trim() } }
    suspend fun updateSourceLang(lang: String) { context.dataStore.edit { it[SOURCE_LANG] = lang } }
    suspend fun updateTargetLang(lang: String) { context.dataStore.edit { it[TARGET_LANG] = lang } }
    suspend fun updateTargetDialect(dialect: String) { context.dataStore.edit { it[TARGET_DIALECT] = dialect } }
    suspend fun updateVolumeRatio(ratio: Float) { context.dataStore.edit { it[VOLUME_RATIO] = ratio } }
    suspend fun updateDubbingMuted(muted: Boolean) { context.dataStore.edit { it[IS_DUBBING_MUTED] = muted } }
    suspend fun updateOriginalVolume(volume: Float) { context.dataStore.edit { it[ORIGINAL_VOLUME] = volume } }
    suspend fun updateOriginalMuted(muted: Boolean) { context.dataStore.edit { it[IS_ORIGINAL_MUTED] = muted } }
    suspend fun updateVoicePersona(voice: String) { context.dataStore.edit { it[VOICE_PERSONA] = voice } }
    suspend fun updateDubbingMode(mode: String) { context.dataStore.edit { it[DUBBING_MODE] = mode } }
    suspend fun updateShowDualSubtitles(show: Boolean) { context.dataStore.edit { it[SHOW_DUAL_SUBTITLES] = show } }
    suspend fun updateOverlayEnabled(enabled: Boolean) { context.dataStore.edit { it[OVERLAY_ENABLED] = enabled } }
    suspend fun updateOverlayControllerPos(x: Int, y: Int) {
        context.dataStore.edit {
            it[OVERLAY_CTRL_X] = x
            it[OVERLAY_CTRL_Y] = y
        }
    }
    suspend fun updateOverlaySubtitlePos(x: Int, y: Int) {
        context.dataStore.edit {
            it[OVERLAY_SUB_X] = x
            it[OVERLAY_SUB_Y] = y
        }
    }
    suspend fun updateOverlaySubtitleLandPos(x: Int, y: Int) {
        context.dataStore.edit {
            it[OVERLAY_SUB_LAND_X] = x
            it[OVERLAY_SUB_LAND_Y] = y
        }
    }
    suspend fun updateSubtitleFontSize(sizeSp: Float) {
        context.dataStore.edit { it[SUBTITLE_FONT_SIZE] = sizeSp.coerceIn(12f, 24f) }
    }
    suspend fun updateSubtitleBgAlpha(alpha: Float) {
        context.dataStore.edit { it[SUBTITLE_BG_ALPHA] = alpha.coerceIn(0.0f, 0.95f) }
    }
    suspend fun updateSubtitleWidthDp(widthDp: Int) {
        context.dataStore.edit { it[SUBTITLE_WIDTH_DP] = widthDp.coerceIn(240, 420) }
    }
    suspend fun updateSubtitleStyle(fontSize: Float, bgAlpha: Float, widthDp: Int) {
        context.dataStore.edit {
            it[SUBTITLE_FONT_SIZE] = fontSize.coerceIn(12f, 24f)
            it[SUBTITLE_BG_ALPHA] = bgAlpha.coerceIn(0.0f, 0.95f)
            it[SUBTITLE_WIDTH_DP] = widthDp.coerceIn(240, 420)
        }
    }
    suspend fun updateAutoCheckUpdates(enabled: Boolean) {
        context.dataStore.edit { it[AUTO_CHECK_UPDATES] = enabled }
    }
    suspend fun updateLastUpdateCheckMs(timestampMs: Long) {
        context.dataStore.edit { it[LAST_UPDATE_CHECK_MS] = timestampMs }
    }
    suspend fun updateSkippedUpdateTag(tagName: String) {
        context.dataStore.edit { it[SKIPPED_UPDATE_TAG] = tagName.trim() }
    }
}
