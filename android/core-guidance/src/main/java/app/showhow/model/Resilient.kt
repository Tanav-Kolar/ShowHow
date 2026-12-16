package app.showhow.model

import app.showhow.Hint
import app.showhow.net.IntentRequest
import app.showhow.net.StepRequest
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Resilience chain wrapping swappable [ModelBackend] instances:
 * 1. Client timeout per call (`backend.intentTimeoutMs` / `backend.stepTimeoutMs`).
 * 2. Fallback order: selected -> server:auto -> on-device (if available), skipping duplicates.
 * 3. Session circuit breaker: 2 consecutive failures from a backend skips it for the rest of the session.
 * 4. Confidence < 0.5 is downgraded to `unclear` / `unsure`.
 * 5. Total failure returns `unclear` / `unsure` (never throws or surfaces an error screen).
 */
class Resilient(
    private val chainProvider: () -> List<ModelBackend>,
    private val confidenceThreshold: Double = DEFAULT_CONFIDENCE_THRESHOLD,
    private val circuitBreakerThreshold: Int = DEFAULT_CIRCUIT_BREAKER_THRESHOLD,
) {
    private val lock = Any()
    private val consecutiveFailures = mutableMapOf<String, Int>()

    fun resetSession() {
        synchronized(lock) {
            consecutiveFailures.clear()
        }
    }

    fun isTripped(backendId: String): Boolean = synchronized(lock) {
        (consecutiveFailures[backendId] ?: 0) >= circuitBreakerThreshold
    }

    suspend fun intent(req: IntentRequest): IntentOut {
        for (backend in orderedUniqueBackends()) {
            if (isTripped(backend.id)) continue
            val res = withTimeoutOrNull(backend.intentTimeoutMs) {
                backend.intent(req)
            } ?: BackendResult.Err(error = "timeout", provider = backend.id)

            when (res) {
                is BackendResult.Ok -> {
                    recordSuccess(backend.id)
                    val out = res.value
                    return if (out.confidence < confidenceThreshold) {
                        UNCLEAR_INTENT.copy(lang = out.lang, confidence = out.confidence)
                    } else {
                        out
                    }
                }
                is BackendResult.Err -> recordFailure(backend.id)
            }
        }
        return UNCLEAR_INTENT
    }

    suspend fun step(req: StepRequest): StepOut {
        for (backend in orderedUniqueBackends()) {
            if (isTripped(backend.id)) continue
            val res = withTimeoutOrNull(backend.stepTimeoutMs) {
                backend.step(req)
            } ?: BackendResult.Err(error = "timeout", provider = backend.id)

            when (res) {
                is BackendResult.Ok -> {
                    recordSuccess(backend.id)
                    val out = res.value
                    return if (out.action == "unsure") {
                        // Preserve a tailored gesture hint from the model (e.g. "Swipe up for all apps")
                        // even when the model reports low confidence for `unsure`.
                        if (out.hint.hi.isNotBlank() && out.hint.en.isNotBlank()) out
                        else UNSURE_STEP.copy(confidence = out.confidence)
                    } else if (out.confidence < confidenceThreshold) {
                        UNSURE_STEP.copy(confidence = out.confidence)
                    } else {
                        out
                    }
                }
                is BackendResult.Err -> recordFailure(backend.id)
            }
        }
        return UNSURE_STEP
    }

    private fun orderedUniqueBackends(): List<ModelBackend> {
        val seen = HashSet<String>()
        val result = ArrayList<ModelBackend>()
        for (b in chainProvider()) {
            if (seen.add(b.id)) {
                result.add(b)
            }
        }
        return result
    }

    private fun recordSuccess(id: String) {
        synchronized(lock) {
            consecutiveFailures[id] = 0
        }
    }

    private fun recordFailure(id: String) {
        synchronized(lock) {
            consecutiveFailures[id] = (consecutiveFailures[id] ?: 0) + 1
        }
    }

    companion object {
        const val DEFAULT_CONFIDENCE_THRESHOLD = 0.5
        const val DEFAULT_CIRCUIT_BREAKER_THRESHOLD = 2

        val UNCLEAR_INTENT = IntentOut(
            kind = "unclear",
            goal = null,
            lang = "mixed",
            confidence = 0.0,
        )

        val UNSURE_STEP = StepOut(
            action = "unsure",
            n = null,
            hint = Hint(
                hi = "मुझे पक्का नहीं पता। थोड़ा ऊपर-नीचे स्क्रॉल करके देखिए।",
                en = "I'm not sure. Try scrolling up or down.",
            ),
            expected = "",
            confidence = 0.0,
        )
    }
}
