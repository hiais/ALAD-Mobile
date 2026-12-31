package com.alad.app.core.locale

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import com.alad.app.core.service.ALADTileService
import com.alad.app.core.service.AudioDubbingForegroundService
import com.alad.app.core.service.OverlayWidgetService
import com.alad.app.data.repository.DubbingSessionRepository
import java.util.Locale

data class AppLanguageOption(
    val tag: String,
    val nativeName: String
)

/**
 * Lightweight per-app UI locale manager without AppCompat dependency:
 * - Android 13+ (API 33+): delegates to platform [LocaleManager] (synced with System Settings).
 * - Android 10–12 (API 29–32): persists tag in SharedPreferences and wraps Context resources.
 */
object AppLocaleManager {

    const val TAG_SYSTEM = ""

    private const val PREFS_NAME = "alad_locale_prefs"
    private const val KEY_APP_LANGUAGE = "app_language_tag"

    val supportedAppLanguages: List<AppLanguageOption> = listOf(
        AppLanguageOption("en", "English"),
        AppLanguageOption("zh-CN", "简体中文"),
        AppLanguageOption("zh-TW", "繁體中文"),
        AppLanguageOption("ja", "日本語"),
        AppLanguageOption("ko", "한국어"),
        AppLanguageOption("es", "Español"),
        AppLanguageOption("fa", "فارسی"),
        AppLanguageOption("ar", "العربية")
    )

    private val supportedTags: Set<String> = supportedAppLanguages.map { it.tag }.toSet()

    /**
     * Maps any BCP-47 tag (including system variants like zh-Hans-CN, zh-Hant-HK, en-US)
     * into one of [supportedAppLanguages] tags, or [TAG_SYSTEM] when blank/unsupported.
     */
    fun normalizeTag(raw: String?): String {
        val cleaned = raw?.trim().orEmpty().replace('_', '-')
        if (cleaned.isEmpty()) return TAG_SYSTEM

        val lower = cleaned.lowercase(Locale.ROOT)
        if (lower == "zh" || lower.startsWith("zh-")) {
            val isTraditional = lower.contains("-hant") ||
                lower.contains("-tw") ||
                lower.contains("-hk") ||
                lower.contains("-mo")
            return if (isTraditional) "zh-TW" else "zh-CN"
        }

        val primary = lower.substringBefore('-')
        return if (primary in supportedTags) primary else TAG_SYSTEM
    }

    fun getSelectedTag(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales
            if (locales == null || locales.isEmpty) return TAG_SYSTEM
            return normalizeTag(locales[0]?.toLanguageTag())
        }
        val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_APP_LANGUAGE, TAG_SYSTEM)
        return normalizeTag(stored)
    }

    fun nativeNameForTag(tag: String): String? =
        supportedAppLanguages.firstOrNull { it.tag == tag }?.nativeName

    /**
     * Applies the chosen app language ([TAG_SYSTEM] for system default).
     * Returns true if the language changed.
     */
    fun setAppLanguage(context: Context, tag: String): Boolean {
        val normalized = normalizeTag(tag)
        if (normalized == getSelectedTag(context)) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localeManager = context.getSystemService(LocaleManager::class.java)
            localeManager?.applicationLocales = if (normalized.isEmpty()) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(normalized)
            }
            ALADTileService.requestTileRefresh(context)
            restartOverlayIfActive(context)
            return true
        }

        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_APP_LANGUAGE, normalized)
            .apply()

        ALADTileService.requestTileRefresh(context)
        if (DubbingSessionRepository.isDubbingRunning.value) {
            try {
                val refreshIntent = Intent(context, AudioDubbingForegroundService::class.java).apply {
                    action = AudioDubbingForegroundService.ACTION_REFRESH_LOCALE
                }
                context.startService(refreshIntent)
            } catch (_: Exception) {}
        }
        restartOverlayIfActive(context)

        findActivity(context)?.recreate()
        return true
    }

    private fun restartOverlayIfActive(context: Context) {
        if (!OverlayWidgetService.isWidgetActive.value) return
        try {
            val appCtx = context.applicationContext
            val overlayIntent = Intent(appCtx, OverlayWidgetService::class.java)
            appCtx.stopService(overlayIntent)
            appCtx.startService(overlayIntent)
        } catch (_: Exception) {}
    }

    /**
     * Wraps base Context in attachBaseContext for API 29–32. No-op on API 33+ where
     * the platform LocaleManager handles per-app locales automatically.
     */
    fun wrapContext(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = normalizeTag(
            base.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_APP_LANGUAGE, TAG_SYSTEM)
        )
        if (tag.isEmpty()) return base
        return createLocalizedContext(base, tag)
    }

    /**
     * Returns a Context configured with the current app locale for long-lived Services
     * (e.g. foreground notification / QS tile) that may outlive a runtime locale switch on API 29–32.
     */
    fun localizedContext(context: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return context
        val tag = getSelectedTag(context)
        if (tag.isEmpty()) return context
        return createLocalizedContext(context, tag)
    }

    private fun createLocalizedContext(base: Context, tag: String): Context {
        val locale = Locale.forLanguageTag(tag)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    private fun findActivity(context: Context): Activity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }
}
