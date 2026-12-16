package app.showhow

import android.Manifest
import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.showhow.accessibility.AccessibilityTreeReader
import app.showhow.diagnostics.DiagnosticsProvider
import app.showhow.model.ModelRegistry
import app.showhow.sanitizer.SanitizeResult
import app.showhow.sanitizer.Sanitizer
import app.showhow.sanitizer.SendLog
import app.showhow.voice.AndroidTts
import app.showhow.voice.CallMicLoop
import app.showhow.voice.ConsentReply
import app.showhow.voice.MidSessionCommand
import app.showhow.voice.PcmAudio
import app.showhow.voice.SarvamBulbulSpeaker
import app.showhow.voice.SpeakDeduper
import app.showhow.voice.SttResult
import app.showhow.voice.VoiceCommands
import app.showhow.voice.VoiceRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Read-only: this service never executes actions or gestures on the user's behalf. */
class ShowhowService : AccessibilityService() {
    companion object {
        private const val ENGINE_TAG = "SHOWHOW_ENGINE"
        private const val SETTLE_DELAY_MS = 150L
        private const val PLANNER_SETTLE_DELAY_MS = 700L
        private const val START_DELAY_MS = 250L
        private const val IDLE_NUDGE_INITIAL_MS = 5_000L
        private const val IDLE_NUDGE_REPEAT_MS = 7_000L

        /** Live connection state of the service (true while bound and running). */
        var isConnected by mutableStateOf(false)
            private set

        /** True while a guided flow session is currently active. */
        var isSessionActive by mutableStateOf(false)
            private set

        /** Spoken hints toggle (in-memory only, defaults ON). */
        var speakHints by mutableStateOf(true)

        /** Live call companion mode (in-memory only, defaults ON when mic permission is granted). */
        var liveCallMode by mutableStateOf(true)

        /** False if Android TTS reports no Hindi voice installed (MainActivity shows install note). */
        var hindiTtsAvailable by mutableStateOf(true)
            private set

        private var instance: ShowhowService? = null

        /** Starts a model-driven planner session for an open goal. Returns false if service is not connected. */
        fun startPlannerGoal(goal: String): Boolean {
            val service = instance ?: return false
            service.beginPlannerSession(goal)
            return true
        }

        fun stopSession() {
            instance?.endSession()
        }

        fun speakNow(hint: Hint, onDone: (() -> Unit)? = null) {
            val svc = instance
            if (svc != null && speakHints) {
                svc.speakDirect(hint, onDone)
            } else {
                onDone?.invoke()
            }
        }

        fun stopSpeaking() {
            instance?.tts?.stop()
        }

        fun repeatLastHint() {
            instance?.repeatCurrentHint()
        }

        fun pauseCallMicForSheet(paused: Boolean) {
            instance?.setSheetMicPause(paused)
        }

        private val WRONG_TAP_HINT = Hint(
            hi = "कोई बात नहीं। चमकते घेरे वाला बटन दबाइए।",
            en = "No worries. Tap the button inside the glowing ring.",
            mr = "काही हरकत नाही. चमकणाऱ्या रिंगमधील बटण दाबा.",
            ta = "பரவாயில்லை. ஒளிரும் வளையத்தில் உள்ள பொத்தானைத் தட்டவும்.",
            te = "పర్వాలేదు. మెరుస్తున్న వలయంలోని బటన్ నొక్కండి.",
            kn = "ಪರವಾಗಿಲ್ಲ. ಹೊಳೆಯುವ ಉಂಗುರದ ಒಳಗಿನ ಬಟನ್ ಟ್ಯಾಪ್ ಮಾಡಿ.",
            ml = "കുഴപ്പമില്ല. തിളങ്ങുന്ന വളയത്തിനുള്ളിലെ ബട്ടൺ ടാപ്പ് ചെയ്യുക.",
            bn = "কোনো ব্যাপার না। উজ্জ্বল বলয়ের ভেতরের বোতামে ট্যাপ করুন।",
            gu = "વાંધો નહીં. ચમકતી રિંગની અંદરનું બટન દબાવો.",
            pa = "ਕੋਈ ਗੱਲ ਨਹੀਂ। ਚਮਕਦੇ ਘੇਰੇ ਵਾਲਾ ਬਟਨ ਦਬਾਓ।",
            or = "କିଛି କଥା ନାହିଁ। ଚମକୁଥିବା ବଳୟ ଭିତର ବଟନ୍ ଦବାନ୍ତୁ।",
        )
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activePlanner: PlannerSource? = null
    private val volumeDown = VolumePressCounter()
    private val buttonCallback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) = openSheet()
    }

    private var overlay: Overlay? = null
    private var engine: StepEngine? = null
    private var tts: SarvamBulbulSpeaker? = null
    private val speakDeduper = SpeakDeduper()
    private var lastSpokenHint: Hint? = null
    private var callMicLoop: CallMicLoop? = null

    private var pausedForBlocked = false
    private var pausedForSheet = false
    private var handlingCallUtterance = false
    private var pendingSuggestedGoal: String? = null
    private var currentStepShow: StepDecision.Show? = null
    private var lastWrongTapAtMs = 0L

    private val settleRunnable = Runnable { onScreenSettled() }

    override fun onServiceConnected() {
        instance = this
        Prefs.init(this)
        isConnected = true
        tts = SarvamBulbulSpeaker(AndroidTts(this))
        hindiTtsAvailable = tts?.hindiVoiceAvailable ?: true
        overlay = Overlay(context = this)
        accessibilityButtonController.registerAccessibilityButtonCallback(buttonCallback)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN &&
            event.action == KeyEvent.ACTION_DOWN &&
            event.repeatCount == 0 &&
            volumeDown.onPress(event.eventTime)
        ) {
            openSheet()
        }
        return false // never consume: the volume must still change
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Ignore events emitted by Showhow's own overlays/sheets.
        if (event.packageName?.toString() == packageName) {
            return
        }

        val diagnostics = DiagnosticsProvider.sink
        if (diagnostics.isTreeDumpEnabled) {
            when (event.eventType) {
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> diagnostics.onWindowStateChanged(rootInActiveWindow)
                AccessibilityEvent.TYPE_VIEW_CLICKED -> diagnostics.onViewClicked(event, interaction = null)
            }
        }

        val activeEngine = engine?.takeIf { it.isActive }
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SELECTED,
            -> {
                val needInteraction = activeEngine != null ||
                    (diagnostics.isRecordingEnabled && event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED)
                if (needInteraction) {
                    val interaction = AccessibilityTreeReader.buildInteraction(event)
                    if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                        diagnostics.onViewClicked(event, interaction)
                    }
                    if (activeEngine != null) {
                        val decision = activeEngine.onInteraction(interaction)
                        if (decision is StepDecision.Done) {
                            diagnostics.onDecision(decision, activeEngine.lastSnapshot)
                            completeSessionWithVoice()
                        } else if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                            handlePossibleWrongTap(interaction, activeEngine.lastSnapshot)
                        }
                    }
                }
            }

            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            -> {
                if (activeEngine != null || diagnostics.isSanitizedLogEnabled || diagnostics.isRecordingEnabled) {
                    val delay = if (activePlanner != null) PLANNER_SETTLE_DELAY_MS else SETTLE_DELAY_MS
                    scheduleSettle(delay)
                }
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        endSession()
        tts?.shutdown()
        tts = null
        serviceScope.cancel()
        SendLog.clear()
        ActionLog.clear()
        DiagnosticsProvider.sink.stopRecording()
        instance = null
        isConnected = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        endSession()
        tts?.shutdown()
        tts = null
        serviceScope.cancel()
        SendLog.clear()
        ActionLog.clear()
        DiagnosticsProvider.sink.stopRecording()
        instance = null
        isConnected = false
        accessibilityButtonController.unregisterAccessibilityButtonCallback(buttonCallback)
        super.onDestroy()
    }

    private fun beginPlannerSession(goal: String) {
        endSession()
        SendLog.resetSessionDedupe()
        ModelRegistry.init(this)
        val loc = Prefs.localizedContext(this)
        val appName = loc.getString(R.string.app_name)
        val refusalText = loc.getString(R.string.refusal_text, appName)
        val refusalHint = Hint(hi = refusalText, en = refusalText)
        val lookingText = loc.getString(R.string.planner_looking)
        val unsureText = loc.getString(R.string.planner_unsure)
        val limitText = loc.getString(R.string.planner_limit)
        val deviceInfo = "${Build.MANUFACTURER} / Android ${Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT}"
        val planner = PlannerSource(
            goal = goal,
            resilient = ModelRegistry.newResilient(),
            scope = serviceScope,
            onDecisionReady = { mainHandler.post { onScreenSettled() } },
            refusalHint = refusalHint,
            lookingHint = Hint(hi = lookingText, en = lookingText),
            unsureHint = Hint(hi = unsureText, en = unsureText),
            limitHint = Hint(hi = limitText, en = limitText),
            deviceInfo = deviceInfo,
            langProvider = { Prefs.currentLang },
            onContractViolation = { msg ->
                if (BuildConfig.DEBUG) Log.w(ENGINE_TAG, "CONTRACT_VIOLATION: $msg")
            },
        )
        activePlanner = planner
        engine = StepEngine(flowId = "planner:$goal", source = planner)
        isSessionActive = true
        ActionLog.start(title = goal, mode = ActionMode.AI_GUIDE)
        speakDeduper.reset()
        lastSpokenHint = null
        startCallMicIfAllowed()
        scheduleSettle(START_DELAY_MS)
    }

    private fun completeSessionWithVoice() {
        cancelIdleNudge()
        stopCallMic()
        activePlanner?.cancel()
        activePlanner = null
        engine = null
        isSessionActive = false
        pausedForBlocked = false
        pendingSuggestedGoal = null
        ActionLog.finish(ActionOutcome.COMPLETED)
        val loc = Prefs.localizedContext(this)
        val doneText = loc.getString(R.string.overlay_complete)
        val doneHint = Hint(hi = doneText, en = doneText)
        overlay?.showDoneAndAutoHide()
        speakIfChanged("done", doneHint)
    }

    private fun endSession() {
        mainHandler.removeCallbacks(settleRunnable)
        cancelIdleNudge()
        stopCallMic()
        tts?.stop()
        speakDeduper.reset()
        lastSpokenHint = null
        pendingSuggestedGoal = null
        pausedForBlocked = false
        currentStepShow = null
        activePlanner?.cancel()
        activePlanner = null
        engine?.stop()
        engine = null
        isSessionActive = false
        ActionLog.finish(ActionOutcome.STOPPED)
        overlay?.hideAll()
    }

    private fun hasMicPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun startCallMicIfAllowed() {
        stopCallMic()
        pausedForBlocked = false
        if (!liveCallMode || !hasMicPermission()) return
        val loop = CallMicLoop(
            isAssistantSpeaking = { tts?.isSpeaking == true },
            onBargeIn = {
                mainHandler.post {
                    tts?.stop()
                }
            },
            onUtterance = { audio -> handleLiveCallUtterance(audio) },
        )
        callMicLoop = loop
        loop.setPaused(pausedForSheet || pausedForBlocked)
        loop.start()
    }

    private fun stopCallMic() {
        callMicLoop?.stop()
        callMicLoop = null
    }

    private fun setSheetMicPause(paused: Boolean) {
        pausedForSheet = paused
        syncCallMicPause()
    }

    private fun syncCallMicPause() {
        callMicLoop?.setPaused(pausedForSheet || pausedForBlocked || handlingCallUtterance)
    }

    private fun speakDirect(
        hint: Hint,
        onDone: (() -> Unit)? = null,
        speechRateOverride: Float? = null,
    ) {
        val engineTts = tts
        hindiTtsAvailable = engineTts?.hindiVoiceAvailable ?: true
        if (!speakHints || engineTts == null) {
            onDone?.invoke()
            return
        }
        lastSpokenHint = hint
        engineTts.speak(hint, speechRateOverride = speechRateOverride) {
            mainHandler.post {
                onDone?.invoke()
            }
        }
    }

    private val idleNudgeRunnable = Runnable {
        if (!isSessionActive || pausedForBlocked || handlingCallUtterance || !speakHints) return@Runnable
        val engineTts = tts ?: return@Runnable
        val hint = lastSpokenHint ?: return@Runnable
        if (!engineTts.isSpeaking) {
            engineTts.speak(hint) {
                mainHandler.post {
                    scheduleIdleNudge(IDLE_NUDGE_REPEAT_MS)
                }
            }
        } else {
            scheduleIdleNudge(IDLE_NUDGE_REPEAT_MS)
        }
    }

    private fun scheduleIdleNudge(delayMs: Long = IDLE_NUDGE_INITIAL_MS) {
        mainHandler.removeCallbacks(idleNudgeRunnable)
        if (isSessionActive && !pausedForBlocked && speakHints) {
            mainHandler.postDelayed(idleNudgeRunnable, delayMs)
        }
    }

    private fun cancelIdleNudge() {
        mainHandler.removeCallbacks(idleNudgeRunnable)
    }

    private fun speakIfChanged(key: String, hint: Hint) {
        lastSpokenHint = hint
        val engineTts = tts
        hindiTtsAvailable = engineTts?.hindiVoiceAvailable ?: true
        if (!speakHints || engineTts == null) return
        if (!speakDeduper.shouldSpeak(key, hint)) return
        val shouldNudge = key != "done" && key != "blocked" && !key.startsWith("say:true")
        cancelIdleNudge()
        engineTts.speak(hint) {
            mainHandler.post {
                if (shouldNudge) {
                    scheduleIdleNudge(IDLE_NUDGE_INITIAL_MS)
                }
            }
        }
    }

    private fun repeatCurrentHint() {
        val hint = lastSpokenHint ?: return
        speakDirect(hint)
    }

    private fun handleLiveCallUtterance(audio: PcmAudio) {
        if (!isSessionActive || handlingCallUtterance) {
            audio.clear()
            return
        }
        handlingCallUtterance = true
        mainHandler.post {
            syncCallMicPause()
        }
        serviceScope.launch(Dispatchers.IO) {
            val sttResult = audio.use { pcm ->
                VoiceRegistry.buildStt(this@ShowhowService)
                    .transcribe(pcm, langHint = Prefs.currentLang.bcp47)
            }
            mainHandler.post {
                if (!isSessionActive) {
                    handlingCallUtterance = false
                    return@post
                }
                if (sttResult is SttResult.Ok) {
                    val pendingGoal = pendingSuggestedGoal
                    if (pendingGoal != null) {
                        when (VoiceCommands.classifyConsent(sttResult.text)) {
                            ConsentReply.YES -> {
                                pendingSuggestedGoal = null
                                handlingCallUtterance = false
                                beginPlannerSession(pendingGoal)
                                return@post
                            }
                            ConsentReply.NO -> {
                                pendingSuggestedGoal = null
                                handlingCallUtterance = false
                                syncCallMicPause()
                                return@post
                            }
                            ConsentReply.OTHER -> {
                                pendingSuggestedGoal = null
                            }
                        }
                    }
                    when (val cmd = VoiceCommands.classify(sttResult.text)) {
                        MidSessionCommand.Stop -> {
                            handlingCallUtterance = false
                            endSession()
                        }
                        MidSessionCommand.Repeat -> {
                            handlingCallUtterance = false
                            syncCallMicPause()
                            repeatCurrentHint()
                        }
                        is MidSessionCommand.Utterance -> {
                            if (cmd.text.isBlank()) {
                                handlingCallUtterance = false
                                syncCallMicPause()
                            } else {
                                routeMidSessionUtterance(cmd.text)
                            }
                        }
                    }
                } else {
                    handlingCallUtterance = false
                    syncCallMicPause()
                }
            }
        }
    }

    private fun handlePossibleWrongTap(interaction: UiInteraction, snapshot: ScreenSnapshot?) {
        if (!isSessionActive || snapshot == null) return
        val show = currentStepShow ?: return
        val now = System.currentTimeMillis()
        if (now - lastWrongTapAtMs < 2_200L) return

        val clickedViewId = interaction.viewId
        val targetEl = snapshot.elementById(show.targetElementId)
        val clickedTarget = (targetEl?.viewId != null && targetEl.viewId == clickedViewId) ||
            (targetEl != null && !interaction.bounds.isEmpty && targetEl.bounds.contains(interaction.bounds))
        if (clickedTarget) return

        // Avoid nagging on system nav, typing, or optional chat-list picks
        // (e.g., when pointing at WhatsApp's Search bar while telling the user they can also tap a chat).
        val vidLower = clickedViewId?.lowercase().orEmpty()
        val clsLower = interaction.className.lowercase()
        if ("back" in vidLower || "home" in vidLower || "recent" in vidLower) return
        if ("edittext" in clsLower) return
        val targetVid = targetEl?.viewId?.lowercase().orEmpty()
        val targetDesc = targetEl?.desc?.lowercase().orEmpty()
        if ("search" in targetVid || "search" in targetDesc) return

        lastWrongTapAtMs = now
        val wrongHint = WRONG_TAP_HINT
        if (targetEl != null && isMeaningfullyVisible(targetEl.bounds)) {
            overlay?.showRingAndHint(targetEl.bounds, wrongHint)
        } else {
            overlay?.showMessage(wrongHint, preserveRing = true)
        }
        speakDirect(wrongHint)
    }

    private fun routeMidSessionUtterance(text: String) {
        val loc = Prefs.localizedContext(this)
        val appName = loc.getString(R.string.app_name)
        val refusalText = loc.getString(R.string.refusal_text, appName)
        val unclearText = loc.getString(R.string.unclear_text)
        val refusalHint = Hint(hi = refusalText, en = refusalText)
        val unclearHint = Hint(hi = unclearText, en = unclearText)
        serviceScope.launch {
            ModelRegistry.init(this@ShowhowService)
            val router = IntentRouter(
                resilient = ModelRegistry.newResilient(),
                refusalHint = refusalHint,
                unclearHint = unclearHint,
                langProvider = { Prefs.currentLang },
            )
            val result = router.route(text)
            handlingCallUtterance = false
            if (!isSessionActive) return@launch
            when (result) {
                is RouteResult.OpenGoal -> beginPlannerSession(result.goal)
                is RouteResult.Suggest -> {
                    pendingSuggestedGoal = result.goal
                    overlay?.showSay(result.reply, autoHide = false)
                    speakDirect(result.reply)
                }
                is RouteResult.Refuse -> {
                    overlay?.showSay(result.hint, autoHide = false)
                    speakDirect(result.hint)
                }
                is RouteResult.Unclear -> {
                    speakDirect(result.hint)
                }
            }
            syncCallMicPause()
        }
    }

    private fun scheduleSettle(delayMs: Long) {
        mainHandler.removeCallbacks(settleRunnable)
        mainHandler.postDelayed(settleRunnable, delayMs)
    }

    private fun onScreenSettled() {
        val snapshot = AccessibilityTreeReader.captureActiveScreen(this, packageName) ?: return
        // Never snapshot Showhow's own window.
        if (snapshot.packageName == packageName) {
            return
        }

        val diagnostics = DiagnosticsProvider.sink
        val debugLogOn = diagnostics.isSanitizedLogEnabled
        val activeEngine = engine?.takeIf { it.isActive }

        val audited = if (debugLogOn || activeEngine != null) {
            Sanitizer.sanitizeWithAudit(snapshot).also {
                SendLog.record(snapshot.packageName, it, deduplicateSession = true)
            }
        } else {
            null
        }
        diagnostics.onScreenSettled(snapshot, audited)

        if (activeEngine == null) return
        val decision = activeEngine.onSnapshot(snapshot)
        diagnostics.onDecision(decision, snapshot)
        renderDecision(decision, snapshot)
    }

    private fun renderDecision(decision: StepDecision, snapshot: ScreenSnapshot) {
        val ov = overlay ?: return
        val loc = Prefs.localizedContext(this)
        val appName = loc.getString(R.string.app_name)

        // Auto-pause live-call mic on blocked/private screens (banking, UPI, password) and resume on leaving.
        val isBlocked = decision is StepDecision.Blocked
        if (pausedForBlocked != isBlocked) {
            pausedForBlocked = isBlocked
            syncCallMicPause()
        }

        currentStepShow = decision as? StepDecision.Show
        when (decision) {
            is StepDecision.Show -> {
                val target = snapshot.elementById(decision.targetElementId)
                if (target != null && isMeaningfullyVisible(target.bounds)) {
                    ov.showRingAndHint(target.bounds, decision.hint)
                    ActionLog.recordStep(decision.hint.textFor(Prefs.currentLang))
                    speakIfChanged("show:${decision.stepId}", decision.hint)
                } else {
                    val canScroll = snapshot.elements.any { it.scrollable && it.visible }
                    if (canScroll) {
                        val (hi, en) = scrollHintFor(snapshot, clippedTarget = target?.bounds)
                        ov.showMessage(hi = hi, en = en)
                        speakIfChanged("show_scroll:${decision.stepId}", Hint(hi = hi, en = en))
                    } else {
                        val msg = loc.getString(R.string.overlay_not_found)
                        val notFoundHint = Hint(hi = msg, en = msg)
                        ov.showMessage(hi = notFoundHint.hi, en = notFoundHint.en)
                        speakIfChanged("show_not_found:${decision.stepId}", notFoundHint)
                    }
                }
            }

            is StepDecision.NotFound -> {
                if (decision.hint == null && decision.preserveRing) {
                    // Silent wait (e.g. planner call under 600 ms): keep existing ring/hint untouched.
                    return
                }
                val customHint = decision.hint
                val hint = when {
                    customHint != null -> customHint
                    decision.canScroll -> {
                        val (hi, en) = scrollHintFor(snapshot, clippedTarget = null)
                        Hint(hi = hi, en = en)
                    }
                    else -> {
                        val msg = loc.getString(R.string.overlay_not_found)
                        Hint(hi = msg, en = msg)
                    }
                }
                ov.showMessage(hint, preserveRing = decision.preserveRing)
                speakIfChanged("not_found:${decision.stepId}", hint)
            }

            is StepDecision.Say -> {
                if (decision.endsSession) {
                    stopCallMic()
                    activePlanner?.cancel()
                    activePlanner = null
                    engine = null
                    isSessionActive = false
                    ActionLog.finish(ActionOutcome.ENDED_EARLY)
                }
                ov.showSay(decision.hint, autoHide = decision.endsSession)
                speakIfChanged("say:${decision.endsSession}", decision.hint)
            }

            is StepDecision.OffPath -> {
                val msg = loc.getString(R.string.overlay_off_path)
                val offPathHint = Hint(hi = msg, en = msg)
                val backBounds = AccessibilityTreeReader.findSystemBackBounds(this)
                if (backBounds != null && !backBounds.isEmpty) {
                    ov.showRingAndHint(backBounds, offPathHint)
                } else {
                    ov.showMessage(hi = offPathHint.hi, en = offPathHint.en)
                }
                speakIfChanged("off_path", offPathHint)
            }

            is StepDecision.Blocked -> {
                val msg = loc.getString(R.string.overlay_blocked, appName)
                val blockedHint = Hint(hi = msg, en = msg)
                ActionLog.markBlocked()
                ov.showMessage(hi = blockedHint.hi, en = blockedHint.en)
                speakIfChanged("blocked", blockedHint)
            }

            is StepDecision.Done -> {
                completeSessionWithVoice()
            }
        }
    }

    private fun isMeaningfullyVisible(bounds: Rect4): Boolean {
        if (bounds.isEmpty) return false
        val dm = resources.displayMetrics
        val minTappablePx = (24f * dm.density).toInt()
        val (usableTop, usableBottom) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = getSystemService(android.view.WindowManager::class.java)
            val metrics = wm?.currentWindowMetrics
            if (metrics != null) {
                val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                    android.view.WindowInsets.Type.statusBars() or
                        android.view.WindowInsets.Type.navigationBars(),
                )
                val fullHeight = metrics.bounds.height()
                insets.top to (fullHeight - insets.bottom).coerceAtLeast(insets.top + minTappablePx)
            } else {
                (24f * dm.density).toInt() to dm.heightPixels
            }
        } else {
            (24f * dm.density).toInt() to dm.heightPixels
        }
        val visibleTop = bounds.top.coerceAtLeast(usableTop)
        val visibleBottom = bounds.bottom.coerceAtMost(usableBottom)
        return (visibleBottom - visibleTop) >= minTappablePx
    }

    private fun scrollHintFor(snapshot: ScreenSnapshot, clippedTarget: Rect4?): Pair<String, String> {
        val loc = Prefs.localizedContext(this)
        val dm = resources.displayMetrics
        if (clippedTarget != null && !clippedTarget.isEmpty) {
            val midY = (clippedTarget.top + clippedTarget.bottom) / 2
            val msg = if (midY < dm.heightPixels / 2) {
                loc.getString(R.string.overlay_scroll_up)
            } else {
                loc.getString(R.string.overlay_scroll)
            }
            return msg to msg
        }
        val canDown = snapshot.elements.any { it.scrollable && it.visible && it.canScrollForward }
        val canUp = snapshot.elements.any { it.scrollable && it.visible && it.canScrollBackward }
        val msg = when {
            canUp && !canDown -> loc.getString(R.string.overlay_scroll_up)
            canUp && canDown -> loc.getString(R.string.overlay_scroll_both)
            else -> loc.getString(R.string.overlay_scroll)
        }
        return msg to msg
    }

    private fun openSheet() {
        startActivity(Intent(this, ListenSheetActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
