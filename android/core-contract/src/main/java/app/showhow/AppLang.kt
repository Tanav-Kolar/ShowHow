package app.showhow

import java.util.Locale

/**
 * All 11 Indian languages supported end-to-end by Sarvam (saaras:v4 STT, sarvam-105b LLM, bulbul:v3 TTS).
 * Note: Sarvam uses "od-IN" for Odia while Android/ISO 639-1 uses "or".
 */
enum class AppLang(
    val bcp47: String,
    val androidTag: String,
    val nativeLabel: String,
    val englishName: String,
    val shortBadge: String,
) {
    EN("en-IN", "en", "English", "English", "EN"),
    HI("hi-IN", "hi", "हिंदी", "Hindi", "हिं"),
    TA("ta-IN", "ta", "தமிழ்", "Tamil", "தமி"),
    TE("te-IN", "te", "తెలుగు", "Telugu", "తె"),
    KN("kn-IN", "kn", "ಕನ್ನಡ", "Kannada", "ಕ"),
    ML("ml-IN", "ml", "മലയാളം", "Malayalam", "മ"),
    BN("bn-IN", "bn", "বাংলা", "Bengali", "বাং"),
    MR("mr-IN", "mr", "मराठी", "Marathi", "मरा"),
    GU("gu-IN", "gu", "ગુજરાતી", "Gujarati", "ગુ"),
    PA("pa-IN", "pa", "ਪੰਜਾਬੀ", "Punjabi", "ਪੰ"),
    OD("od-IN", "or", "ଓଡ଼ିଆ", "Odia", "ଓଡ଼ି"),
    ;

    fun toJavaLocale(): Locale = Locale.Builder().setLanguage(androidTag).setRegion("IN").build()

    companion object {
        fun fromCode(code: String?): AppLang? {
            val norm = code?.trim()?.lowercase(Locale.US)?.replace('_', '-') ?: return null
            if (norm.isEmpty()) return null
            entries.firstOrNull {
                it.bcp47.lowercase(Locale.US) == norm || it.androidTag.lowercase(Locale.US) == norm
            }?.let { return it }
            val prefix = norm.substringBefore('-')
            return when (prefix) {
                "od", "or" -> OD
                else -> entries.firstOrNull { it.androidTag == prefix }
            }
        }

        fun fromLocale(locale: Locale?): AppLang {
            return fromCode(locale?.language) ?: EN
        }
    }
}

/** Resolves a single-language hint line for [lang]. */
fun Hint.textFor(lang: AppLang): String {
    val localized = when (lang) {
        AppLang.EN -> en
        AppLang.HI -> hi
        AppLang.TA -> ta
        AppLang.TE -> te
        AppLang.KN -> kn
        AppLang.ML -> ml
        AppLang.BN -> bn
        AppLang.MR -> mr
        AppLang.GU -> gu
        AppLang.PA -> pa
        AppLang.OD -> or
    }
    if (!localized.isNullOrBlank()) return localized
    return if (lang == AppLang.EN) {
        en.ifBlank { hi }
    } else {
        hi.ifBlank { en }
    }
}

enum class SetupStep {
    LANGUAGE,
    PERMISSIONS,
    READY,
}

/** Pure-Kotlin readiness and onboarding entry routing. */
object SetupRouter {
    fun isReady(serviceConnected: Boolean, micGranted: Boolean): Boolean =
        serviceConnected && micGranted

    /**
     * Returns null when the app is ready and should open MainActivity directly.
     * Otherwise returns the exact SetupStep to open:
     * - If a language is already saved, jump straight to PERMISSIONS (self-healing when OEM kills service).
     * - Otherwise start at LANGUAGE.
     */
    fun entryStep(
        serviceConnected: Boolean,
        micGranted: Boolean,
        hasSavedLanguage: Boolean,
    ): SetupStep? {
        if (isReady(serviceConnected, micGranted)) return null
        return if (hasSavedLanguage) SetupStep.PERMISSIONS else SetupStep.LANGUAGE
    }
}
