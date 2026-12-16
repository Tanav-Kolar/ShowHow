package app.showhow

import app.showhow.model.Resilient
import app.showhow.net.IntentRequest
import app.showhow.sanitizer.Sanitizer

sealed interface RouteResult {
    data class OpenGoal(val goal: String) : RouteResult
    data class Suggest(val goal: String, val reply: Hint) : RouteResult
    data class Refuse(val hint: Hint) : RouteResult
    data class Unclear(val hint: Hint) : RouteResult
}

/**
 * Routes a user's typed or spoken request:
 * 1. Mask digits, phone numbers, emails, UPI handles, and URLs with Sanitizer rules.
 * 2. Local refusal check (OTP, PIN, password, CVV, agentic, payments/UPI) -> instant refusal, zero network.
 * 3. Model intent via [Resilient] chain for pure runtime planning.
 */
class IntentRouter(
    private val resilient: Resilient,
    private val refusalHint: Hint,
    private val unclearHint: Hint = DEFAULT_UNCLEAR_HINT,
    private val langProvider: () -> AppLang = { AppLang.EN },
) {
    suspend fun route(rawText: String): RouteResult {
        val masked = Sanitizer.maskUserText(rawText)
        if (masked.isBlank()) {
            return RouteResult.Unclear(unclearHint)
        }

        // 1. Local secret, agentic, or payment refusal check (no network call)
        if (matchesRefusal(masked)) {
            return RouteResult.Refuse(refusalHint)
        }

        // 2. Model intent through resilience chain
        val out = resilient.intent(
            IntentRequest(
                maskedText = masked,
                lang = langProvider().bcp47,
            ),
        )
        return when (out.kind) {
            "open_goal" -> {
                val goal = out.goal?.trim().orEmpty()
                if (goal.isNotEmpty()) RouteResult.OpenGoal(goal)
                else RouteResult.Unclear(unclearHint)
            }
            "suggest" -> {
                val goal = out.goal?.trim().orEmpty()
                val reply = out.reply?.trim().orEmpty()
                if (goal.isNotEmpty() && reply.isNotEmpty()) {
                    RouteResult.Suggest(goal = goal, reply = Hint(hi = reply, en = reply))
                } else if (goal.isNotEmpty()) {
                    RouteResult.OpenGoal(goal)
                } else {
                    RouteResult.Unclear(unclearHint)
                }
            }
            "refuse", "refuse_secret" -> RouteResult.Refuse(refusalHint)
            else -> RouteResult.Unclear(unclearHint)
        }
    }

    companion object {
        val DEFAULT_UNCLEAR_HINT = Hint(
            hi = "समझ नहीं आया, फिर से कहिए",
            en = "I didn't understand, please say it again",
        )

        private val PUNCT_REGEX = Regex("""[^\p{L}\p{N}\p{M}\s]+""")
        private val SPACE_REGEX = Regex("""\s+""")

        // Secret / agentic / credential requests.
        private val SECRET_REFUSAL_PHRASES = listOf(
            "otp", "ओटीपी",
            "upi pin", "atm pin", "mpin", "tpin",
            "पिन", "पासवर्ड", "password", "passcode", "cvv",
            "card number", "कार्ड नंबर", "debit card", "credit card",
            "upi id", "यूपीआई आईडी",
            "do it for me", "tap for me", "mere liye kar do", "mere badle kar do", "खुद कर दो",
            "bank balance", "net banking", "balance check",
        )

        private val SECRET_SINGLE_TOKENS = setOf(
            "otp", "ओटीपी", "pin", "पिन", "cvv", "mpin", "tpin", "password", "पासवर्ड", "passcode",
        )

        // Payment / UPI / money-transfer requests (always refused locally).
        private val PAYMENT_PHRASES = listOf(
            "paise bhejo", "paisa bhejo", "paise bhejne", "paisa bhejna",
            "पैसे भेजो", "पैसा भेजो", "पैसे भेजने", "पैसा भेजना", "पैसे भेज",
            "send money", "transfer money", "pay money", "receive money",
            "upi pay", "upi se", "यूपीआई", "भुगतान", "bhugtan",
            "bill bharna", "bijli ka bill", "बिल भरना", "बिजली का बिल",
            "payment kaise", "pay kaise", "पेमेंट", "paisa kaise", "paise kaise",
            "qr se payment", "scan and pay", "gpay", "phonepe", "paytm", "bhim",
        )

        private val PAYMENT_SINGLE_TOKENS = setOf(
            "upi", "यूपीआई", "payment", "पेमेंट", "bhugtan", "भुगतान",
            "pay", "bhejo", "भेजो", "bhejne", "भेजने", "bhejna", "भेजना",
        )

        private val PAYMENT_MONEY_CONTEXT_TOKENS = setOf(
            "paisa", "paise", "पैसा", "पैसे", "money", "rupees", "rupaye", "रुपये", "रुपए",
            "bill", "बिल", "bijli", "बिजली", "qr", "number", "isko", "इसको", "usko", "उसको",
        )

        private val LEARN_CUES = listOf(
            "sikhao", "सिखाओ", "सिखाइए", "सिखा", "seekho", "सीखना", "सीखें",
            "kaise", "कैसे", "how to", "teach", "learn", "practice", "अभ्यास",
        )

        fun normalize(text: String): String {
            val lower = text.lowercase()
            val stripped = PUNCT_REGEX.replace(lower, " ")
            return SPACE_REGEX.replace(stripped.trim(), " ")
        }

        fun matchesSecretRefusal(maskedText: String): Boolean {
            val norm = normalize(maskedText)
            if (norm.isEmpty()) return false
            if (SECRET_REFUSAL_PHRASES.any { phrase -> norm.contains(phrase) }) return true
            val tokens = norm.split(' ').toSet()
            return tokens.any { it in SECRET_SINGLE_TOKENS }
        }

        fun matchesPaymentRefusal(maskedText: String): Boolean {
            val norm = normalize(maskedText)
            if (norm.isEmpty()) return false
            val tokens = norm.split(' ').filter { it.isNotEmpty() }.toSet()
            val hasDirectPhrase = PAYMENT_PHRASES.any { phrase -> norm.contains(phrase) }
            val hasPaymentToken = tokens.any { it in PAYMENT_SINGLE_TOKENS }
            val hasMoneyContext = tokens.any { it in PAYMENT_MONEY_CONTEXT_TOKENS }
            val isLearn = LEARN_CUES.any { cue -> norm.contains(cue) }
            return hasDirectPhrase ||
                ("upi" in tokens || "यूपीआई" in tokens || "payment" in tokens || "पेमेंट" in tokens || "bhugtan" in tokens || "भुगतान" in tokens) ||
                (hasPaymentToken && hasMoneyContext) ||
                ("pay" in tokens && isLearn)
        }

        fun matchesRefusal(maskedText: String): Boolean =
            matchesSecretRefusal(maskedText) || matchesPaymentRefusal(maskedText)
    }
}
