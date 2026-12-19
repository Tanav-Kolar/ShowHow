package app.showhow

import android.app.LocaleManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.showhow.net.Egress
import java.util.Locale

/**
 * Minimal local preferences (DEC-003, DEC-013).
 * Stores ONLY non-sensitive app settings (language, onboarding state, voice toggles, optional server URL).
 * Never stores API keys, screen snapshots, UI text, audio, transcripts, or PII.
 */
object Prefs {
    private const val FILE_NAME = "showhow_prefs"
    private const val KEY_LANG = "language_code"
    private const val KEY_ONBOARDING_DONE = "onboarding_completed"
    private const val KEY_SPEAK_HINTS = "speak_hints"
    private const val KEY_LIVE_CALL_MODE = "live_call_mode"
    private const val KEY_SERVER_URL = "server_url"

    /** Compose-observable current language. */
    var currentLang by mutableStateOf(AppLang.EN)
        private set

    @Volatile
    private var initialized = false

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun init(context: Context) {
        if (initialized) return
        val p = prefs(context)
        val saved = AppLang.fromCode(p.getString(KEY_LANG, null))
        currentLang = saved ?: readSystemAppLocale(context) ?: AppLang.fromLocale(Locale.getDefault())
        ShowhowService.speakHints = p.getBoolean(KEY_SPEAK_HINTS, true)
        ShowhowService.liveCallMode = p.getBoolean(KEY_LIVE_CALL_MODE, true)
        val savedServerUrl = p.getString(KEY_SERVER_URL, null).orEmpty()
        if (savedServerUrl.isNotBlank() && Egress.isValidBaseUrl(savedServerUrl, BuildConfig.DEBUG)) {
            Egress.baseUrl = savedServerUrl
        }
        initialized = true
    }

    fun hasSavedLanguage(context: Context): Boolean {
        val p = prefs(context)
        if (!p.getString(KEY_LANG, null).isNullOrBlank()) return true
        return readSystemAppLocale(context) != null
    }

    fun getLanguage(context: Context): AppLang {
        init(context)
        return currentLang
    }

    fun setLanguage(context: Context, lang: AppLang) {
        init(context)
        currentLang = lang
        prefs(context).edit().putString(KEY_LANG, lang.bcp47).apply()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val lm = context.getSystemService(LocaleManager::class.java)
                lm?.applicationLocales = LocaleList.forLanguageTags(lang.androidTag)
            }
        }
    }

    fun isOnboardingCompleted(context: Context): Boolean {
        init(context)
        return prefs(context).getBoolean(KEY_ONBOARDING_DONE, false)
    }

    fun setOnboardingCompleted(context: Context, done: Boolean) {
        init(context)
        prefs(context).edit().putBoolean(KEY_ONBOARDING_DONE, done).apply()
    }

    fun setSpeakHints(context: Context, enabled: Boolean) {
        init(context)
        ShowhowService.speakHints = enabled
        prefs(context).edit().putBoolean(KEY_SPEAK_HINTS, enabled).apply()
    }

    fun setLiveCallMode(context: Context, enabled: Boolean) {
        init(context)
        ShowhowService.liveCallMode = enabled
        prefs(context).edit().putBoolean(KEY_LIVE_CALL_MODE, enabled).apply()
    }

    fun getServerUrl(context: Context): String {
        init(context)
        return prefs(context).getString(KEY_SERVER_URL, null).orEmpty()
    }

    /** Saves a validated server URL (blank resets to [BuildConfig.SERVER_BASE_URL]). Returns false if invalid. */
    fun setServerUrl(context: Context, raw: String): Boolean {
        init(context)
        val trimmed = raw.trim().trimEnd('/')
        if (!Egress.isValidBaseUrl(trimmed, BuildConfig.DEBUG)) return false
        Egress.baseUrl = trimmed
        prefs(context).edit().putString(KEY_SERVER_URL, trimmed).apply()
        return true
    }

    /**
     * Returns a Context configured with the user's chosen [AppLang] so resources resolve cleanly
     * across both API 26–32 and long-lived AccessibilityService instances.
     */
    fun localizedContext(base: Context): Context {
        val lang = getLanguage(base)
        val locale = lang.toJavaLocale()
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    private fun readSystemAppLocale(context: Context): AppLang? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return runCatching {
            val lm = context.getSystemService(LocaleManager::class.java)
            val list = lm?.applicationLocales
            if (list != null && !list.isEmpty) AppLang.fromLocale(list[0]) else null
        }.getOrNull()
    }
}
