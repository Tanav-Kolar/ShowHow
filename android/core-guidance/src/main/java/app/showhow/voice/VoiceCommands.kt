package app.showhow.voice

sealed interface MidSessionCommand {
    data object Stop : MidSessionCommand
    data object Repeat : MidSessionCommand
    data class Utterance(val text: String) : MidSessionCommand
}

enum class ConsentReply {
    YES,
    NO,
    OTHER,
}

/**
 * Fast local classifier for live-call mid-session utterances and consent replies
 * so session controls run 100% on-device with zero model calls.
 */
object VoiceCommands {
    private val STOP_PHRASES = setOf(
        "stop",
        "end",
        "end call",
        "cancel",
        "done",
        "ho gaya",
        "hogaya",
        "हो गया",
        "ruk jao",
        "ruko",
        "rok do",
        "roko",
        "रोको",
        "रोक दो",
        "रुक जाओ",
        "रुको",
        "band karo",
        "band kar do",
        "बंद करो",
        "बंद कर दो",
        "bas",
        "बस",
    )

    private val REPEAT_PHRASES = setOf(
        "repeat",
        "say it again",
        "say again",
        "again",
        "what",
        "dobara",
        "dobara bolo",
        "dobara sunao",
        "dobara sunaiye",
        "दोबारा",
        "दोबारा बोलो",
        "दोबारा सुनाइए",
        "phir se",
        "fir se",
        "phir se bolo",
        "फिर से",
        "फिर से बोलो",
        "kya kaha",
        "क्या कहा",
        "kya bola",
        "क्या बोला",
    )

    private val YES_PHRASES = setOf(
        "yes", "yeah", "yep", "yup", "ok", "okay", "sure", "alright", "please",
        "yes please", "do it", "show me", "go ahead", "start", "let's do it", "lets do it",
        "again", "one more time", "ek baar aur", "एक बार और",
        "haan", "ha", "han", "haanji", "hanji", "haan ji", "ji", "ji haan", "theek hai", "thik hai",
        "karo", "kar do", "chalo", "sikhao", "dikhao", "dikhaiye", "haan karo", "haan dikhao", "haan dikhaiye",
        "हाँ", "हां", "हां जी", "हाँ जी", "जी", "जी हाँ", "ठीक है", "करो", "कर दो", "चलो", "सिखाओ", "दिखाओ", "दिखाइए",
        "होय", "हो", "आहे", "करा",
        "ஆமாம்", "ஆம்", "சரி",
        "అవును", "సరే",
        "ಹೌದು", "ಸರಿ",
        "അതെ", "ശരി",
        "হ্যাঁ", "ঠিক আছে",
        "હા", "સારું",
        "ਹਾਂ", "ਠੀਕ ਹੈ",
        "ହଁ", "ଠିକ୍ ଅଛି",
    )

    private val NO_PHRASES = setOf(
        "no", "nope", "nah", "no thanks", "not now", "cancel", "leave it", "skip",
        "i am ready", "im ready", "ready", "taiyar hoon", "तैयार हूँ",
        "nahi", "nahin", "na", "mat", "mat karo", "rehne do", "baad mein", "chhodo", "chodo",
        "नहीं", "नही", "ना", "मत", "मत करो", "रहने दो", "बाद में", "छोड़ो",
        "नाही", "नको",
        "இல்லை", "வேண்டாம்",
        "కాదు", "వద్దు",
        "ಇಲ್ಲ", "ಬೇಡ",
        "ഇല്ല", "വേണ്ട",
        "না",
        "ના",
        "ਨਹੀਂ",
        "ନା",
    )

    private fun normalize(rawText: String): String =
        rawText
            .trim()
            .lowercase()
            .replace(Regex("""[^\p{L}\p{N}\p{M}\s]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    fun classify(rawText: String): MidSessionCommand {
        val norm = normalize(rawText)
        if (norm.isEmpty()) return MidSessionCommand.Utterance("")
        if (norm in STOP_PHRASES) return MidSessionCommand.Stop
        if (norm in REPEAT_PHRASES) return MidSessionCommand.Repeat
        return MidSessionCommand.Utterance(rawText.trim())
    }

    /**
     * Classifies a user's spoken or typed reply to a diagnostic consent prompt.
     */
    fun classifyConsent(rawText: String): ConsentReply {
        val norm = normalize(rawText)
        if (norm.isEmpty()) return ConsentReply.OTHER
        if (norm in YES_PHRASES) return ConsentReply.YES
        if (norm in NO_PHRASES) return ConsentReply.NO
        val tokens = norm.split(' ')
        if (tokens.size <= 4) {
            if (tokens.any { it in NO_PHRASES }) return ConsentReply.NO
            if (tokens.any { it in YES_PHRASES }) return ConsentReply.YES
        }
        return ConsentReply.OTHER
    }
}
