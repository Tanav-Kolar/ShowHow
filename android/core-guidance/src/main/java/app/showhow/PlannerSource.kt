package app.showhow

import app.showhow.model.Resilient
import app.showhow.model.StepOut
import app.showhow.net.StepHistoryEntry
import app.showhow.net.StepRequest
import app.showhow.sanitizer.SanitizeResult
import app.showhow.sanitizer.Sanitizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.security.MessageDigest

/**
 * Runtime model-driven [StepSource].
 *
 * [next] stays synchronous and pure: on a cache miss it kicks off one async model call
 * (cancelling any stale in-flight call), returns [StepDecision.NotFound] (showing "Looking..."
 * only after [lookingDelayMs]), and invokes [onDecisionReady] when the model replies so the
 * service re-runs `engine.onSnapshot` with the latest snapshot.
 */
class PlannerSource(
    private val goal: String,
    private val resilient: Resilient,
    private val scope: CoroutineScope,
    private val onDecisionReady: () -> Unit,
    private val refusalHint: Hint,
    private val lookingHint: Hint = LOOKING_HINT,
    private val unsureHint: Hint = UNSURE_HINT,
    private val limitHint: Hint = LIMIT_HINT,
    private val deviceInfo: String? = null,
    private val langProvider: () -> AppLang = { AppLang.EN },
    private val quirks: List<StepQuirk> = listOf(SliderCompletionQuirk(), WhatsappPhotoPickerQuirk()),
    private val lookingDelayMs: Long = 600L,
    private val maxSteps: Int = MAX_STEPS,
    private val maxConsecutiveUnsure: Int = MAX_CONSECUTIVE_UNSURE,
    private val maxScrollableUnsure: Int = MAX_SCROLLABLE_UNSURE,
    private val unsureCooldownMs: Long = UNSURE_COOLDOWN_MS,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val onContractViolation: (String) -> Unit = {},
) : StepSource {

    private data class CachedDecision(
        val decision: StepDecision,
        val chosenN: Int? = null,
    )

    private val lock = Any()
    private val cache = mutableMapOf<String, CachedDecision>()
    private val history = mutableListOf<StepHistoryEntry>()
    private var lastShownPayloadJson: String? = null
    private var lastShownHintEn: String? = null
    private var stepCount = 0
    private var consecutiveUnsure = 0
    private var lastUnsureAtMs = Long.MIN_VALUE

    // Tracks the primary target app once entered (e.g. com.whatsapp, com.android.vending)
    // so straying into an unrelated app emits StepDecision.OffPath and rings Back.
    private var activeTargetPkg: String? = null

    private var inFlightSignature: String? = null
    private var inFlightJob: Job? = null
    private var lookingVisibleForSignature: String? = null

    override fun next(session: SessionState, screen: ScreenSnapshot): StepDecision {
        val sanitized = Sanitizer.sanitize(screen)
        if (sanitized is SanitizeResult.Blocked) {
            cancel()
            return StepDecision.Blocked
        }
        val ok = sanitized as SanitizeResult.Ok
        val payloadJson = Sanitizer.toJson(ok.payload)

        synchronized(lock) {
            val targetPkg = activeTargetPkg
            if (targetPkg != null &&
                screen.packageName.isNotEmpty() &&
                screen.packageName != targetPkg &&
                !isAllowedAuxiliaryPackage(screen.packageName)
            ) {
                cancel()
                return StepDecision.OffPath
            }

            for (quirk in quirks) {
                val quirkDecision = quirk.onSnapshot(screen)
                if (quirkDecision != null) {
                    if (quirkDecision is StepDecision.Done) cancel()
                    return quirkDecision
                }
            }

            // Advance stepCount and record changed_as_expected once the screen moves on from a shown step.
            val prevShown = lastShownPayloadJson
            if (prevShown != null && payloadJson != prevShown) {
                if (history.isNotEmpty()) {
                    val lastIdx = history.lastIndex
                    history[lastIdx] = history[lastIdx].copy(changedAsExpected = true)
                }
                stepCount++
                lastShownPayloadJson = null
            }

            val sig = signatureFor(payloadJson, goal, stepCount)
            cache[sig]?.let { cached ->
                val dec = cached.decision
                if (dec is StepDecision.Show && cached.chosenN != null) {
                    val freshTargetId = ok.localMap[cached.chosenN]
                    if (freshTargetId != null) {
                        return dec.copy(targetElementId = freshTargetId)
                    }
                }
                return dec
            }

            val hasScrollableList = screen.elements.any { it.scrollable && it.visible }
            val effectiveUnsureLimit = if (hasScrollableList) maxScrollableUnsure else maxConsecutiveUnsure

            if (stepCount >= maxSteps || consecutiveUnsure >= effectiveUnsureLimit) {
                val limitDecision = StepDecision.Say(limitHint, endsSession = true)
                cache[sig] = CachedDecision(limitDecision)
                return limitDecision
            }

            if (inFlightSignature != sig) {
                inFlightJob?.cancel()
                inFlightSignature = sig
                lookingVisibleForSignature = null

                val historySnapshot = history.takeLast(MAX_HISTORY)
                val langCode = langProvider().bcp47
                inFlightJob = scope.launch {
                    val lookingJob = launch {
                        delay(lookingDelayMs)
                        var shouldNotify = false
                        synchronized(lock) {
                            if (inFlightSignature == sig && !cache.containsKey(sig)) {
                                lookingVisibleForSignature = sig
                                shouldNotify = true
                            }
                        }
                        if (shouldNotify) onDecisionReady()
                    }

                    val stepOut = resilient.step(
                        StepRequest(
                            goal = goal,
                            history = historySnapshot,
                            screen = ok.payload,
                            device = deviceInfo,
                            lang = langCode,
                        ),
                    )
                    lookingJob.cancel()

                    var shouldNotify = false
                    synchronized(lock) {
                        if (inFlightSignature == sig) {
                            val mapped = mapStepOut(stepOut, ok.localMap, screen, payloadJson, effectiveUnsureLimit)
                            val chosenN = if (mapped is StepDecision.Show) stepOut.n else null
                            cache[sig] = CachedDecision(mapped, chosenN = chosenN)
                            inFlightSignature = null
                            lookingVisibleForSignature = null
                            shouldNotify = true
                        }
                    }
                    if (shouldNotify) onDecisionReady()
                }
            }

            val hint = if (lookingVisibleForSignature == sig) lookingHint else null
            return StepDecision.NotFound(
                stepId = "planner-looking",
                hint = hint,
                canScroll = false,
                preserveRing = true,
            )
        }
    }

    override fun onInteraction(session: SessionState, screen: ScreenSnapshot, interaction: UiInteraction): StepDecision? {
        synchronized(lock) {
            for (quirk in quirks) {
                val quirkDecision = quirk.onInteraction(screen, interaction)
                if (quirkDecision != null) {
                    cancel()
                    return quirkDecision
                }
            }
            return null
        }
    }

    private fun isAllowedAuxiliaryPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return lower == "com.android.systemui" ||
            "launcher" in lower ||
            "inputmethod" in lower ||
            "keyboard" in lower ||
            "gboard" in lower ||
            "documentsui" in lower ||
            "permissioncontroller" in lower ||
            "packageinstaller" in lower ||
            lower == "com.google.android.gms" ||
            quirks.any { it.isAuxiliaryPackage(pkg) }
    }

    private fun mapStepOut(
        out: StepOut,
        localMap: Map<Int, Int>,
        screen: ScreenSnapshot,
        payloadJson: String,
        effectiveUnsureLimit: Int,
    ): StepDecision {
        return when (out.action) {
            "point" -> {
                val targetId = out.n?.let { localMap[it] }
                if (targetId == null) {
                    onContractViolation("Planner returned n=${out.n} outside localMap keys=${localMap.keys}")
                    recordUnsure(limit = maxConsecutiveUnsure)
                } else {
                    consecutiveUnsure = 0
                    if (activeTargetPkg == null &&
                        screen.packageName.isNotEmpty() &&
                        !isAllowedAuxiliaryPackage(screen.packageName)
                    ) {
                        activeTargetPkg = screen.packageName
                    }
                    val targetEl = screen.elementById(targetId)
                    quirks.forEach { it.onTargetShown(screen, targetEl) }

                    val isRepeatHint = lastShownHintEn != null && lastShownHintEn.equals(out.hint.en, ignoreCase = true)
                    val nextNum = if (isRepeatHint) stepCount.coerceAtLeast(1) else stepCount + 1
                    if (!isRepeatHint) {
                        history.add(StepHistoryEntry(hintEn = out.hint.en, changedAsExpected = false))
                        if (history.size > MAX_HISTORY) history.removeAt(0)
                    }
                    lastShownHintEn = out.hint.en
                    lastShownPayloadJson = if (isRepeatHint) null else payloadJson
                    StepDecision.Show(
                        stepId = "planner-$nextNum",
                        targetElementId = targetId,
                        hint = out.hint,
                        isLast = false,
                    )
                }
            }
            "done" -> {
                consecutiveUnsure = 0
                StepDecision.Done
            }
            "refuse" -> StepDecision.Say(refusalHint, endsSession = true)
            else -> recordUnsure(customHint = out.hint, limit = effectiveUnsureLimit)
        }
    }

    private fun recordUnsure(customHint: Hint? = null, limit: Int = maxConsecutiveUnsure): StepDecision {
        val hasCustomHint = customHint != null &&
            customHint.hi.isNotBlank() &&
            customHint.en.isNotBlank() &&
            customHint != UNSURE_HINT &&
            customHint != unsureHint
        val now = nowMs()
        val withinBurstCooldown = hasCustomHint &&
            lastUnsureAtMs != Long.MIN_VALUE &&
            (now - lastUnsureAtMs) < unsureCooldownMs
        if (!withinBurstCooldown) {
            consecutiveUnsure++
            lastUnsureAtMs = now
        }
        return if (consecutiveUnsure >= limit) {
            StepDecision.Say(limitHint, endsSession = true)
        } else {
            val chosenHint = if (hasCustomHint) customHint else unsureHint
            StepDecision.NotFound(
                stepId = "planner-unsure",
                hint = chosenHint,
                canScroll = true,
                preserveRing = true,
            )
        }
    }

    fun cancel() {
        synchronized(lock) {
            inFlightJob?.cancel()
            inFlightJob = null
            inFlightSignature = null
            lookingVisibleForSignature = null
        }
    }

    companion object {
        const val MAX_STEPS = 15
        const val MAX_CONSECUTIVE_UNSURE = 3
        const val MAX_SCROLLABLE_UNSURE = 6
        const val UNSURE_COOLDOWN_MS = 2_500L
        const val MAX_HISTORY = 8

        val LOOKING_HINT = Hint(
            hi = "देख रहा हूँ…",
            en = "Looking…",
        )

        val UNSURE_HINT = Hint(
            hi = "मुझे पक्का नहीं पता। थोड़ा ऊपर-नीचे स्क्रॉल करके देखिए।",
            en = "I'm not sure. Try scrolling up or down.",
        )

        val LIMIT_HINT = Hint(
            hi = "मैं यहाँ मदद नहीं कर पा रहा…",
            en = "I can't help further here…",
        )

        fun signatureFor(payloadJson: String, goal: String, stepCount: Int): String {
            val md = MessageDigest.getInstance("SHA-256")
            val bytes = md.digest("$payloadJson|$goal|$stepCount".toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
