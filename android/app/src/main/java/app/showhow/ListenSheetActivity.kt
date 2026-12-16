package app.showhow

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showhow.model.ModelRegistry
import app.showhow.voice.ConsentReply
import app.showhow.voice.MidSessionCommand
import app.showhow.voice.Recorder
import app.showhow.voice.SttResult
import app.showhow.voice.VoiceCommands
import app.showhow.voice.VoiceRegistry
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Minimal floating voice bar over the active app.
 *
 * Own translucent task (see manifest), so finish() drops the user straight back into
 * whatever app they were using. Auto-listens on open when mic permission is granted,
 * animates live voice amplitude bars, and hands off smoothly to Live Call Mode once
 * intent is understood.
 */
class ListenSheetActivity : ComponentActivity() {
    private var micGranted by mutableStateOf(false)
    private var micPermanentlyDenied by mutableStateOf(false)
    private var pendingStartRecording by mutableStateOf(false)

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
        micPermanentlyDenied = !granted && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        if (granted) {
            pendingStartRecording = true
        }
    }

    override fun attachBaseContext(newBase: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            super.attachBaseContext(Prefs.localizedContext(newBase))
        } else {
            super.attachBaseContext(newBase)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        ModelRegistry.init(this)
        micGranted = hasMicPermission()
        if (SetupActivity.isOnReadyScreen) {
            Toast.makeText(this, getString(R.string.setup_try_it_toast), Toast.LENGTH_SHORT).show()
        }
        setContent { ShowhowTheme { VoicePillOverlay() } }
    }

    override fun onResume() {
        super.onResume()
        micGranted = hasMicPermission()
        if (micGranted) micPermanentlyDenied = false
        ShowhowService.stopSpeaking()
        ShowhowService.pauseCallMicForSheet(true)
    }

    override fun onPause() {
        ShowhowService.pauseCallMicForSheet(false)
        super.onPause()
    }

    private fun hasMicPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun openAppSettings() {
        startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            ),
        )
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    @Composable
    private fun VoicePillOverlay() {
        var showServiceOffWarning by remember { mutableStateOf(false) }
        var showMorePanel by remember { mutableStateOf(false) }
        var queryText by remember { mutableStateOf("") }
        var isRecording by remember { mutableStateOf(false) }
        var isTranscribing by remember { mutableStateOf(false) }
        var isRouting by remember { mutableStateOf(false) }
        var liveLevel by remember { mutableFloatStateOf(0f) }
        var heardText by remember { mutableStateOf<String?>(null) }
        var feedbackBanner by remember { mutableStateOf<String?>(null) }
        var feedbackIsError by remember { mutableStateOf(false) }
        var autoRearmCount by remember { mutableIntStateOf(0) }
        var autoStartedOnce by remember { mutableStateOf(false) }
        var pendingSuggestion by remember { mutableStateOf<RouteResult.Suggest?>(null) }

        val recorder = remember { Recorder() }
        var voiceJob by remember { mutableStateOf<Job?>(null) }
        val scope = rememberCoroutineScope()

        val appName = stringResource(R.string.app_name)
        val refusalMsg = stringResource(R.string.refusal_text, appName)
        val refusalHint = remember(refusalMsg) { Hint(hi = refusalMsg, en = refusalMsg) }
        val unclearMsg = stringResource(R.string.unclear_text)
        val unclearHint = remember(unclearMsg) { Hint(hi = unclearMsg, en = unclearMsg) }

        DisposableEffect(Unit) {
            onDispose {
                recorder.requestStop()
                voiceJob?.cancel()
            }
        }

        lateinit var startVoiceCapture: () -> Unit

        fun scheduleVoiceRearm(promptHint: Hint, fallbackDelayMs: Long = 3_400L) {
            if (autoRearmCount >= MAX_AUTO_REARMS || isFinishing || showMorePanel) {
                ShowhowService.speakNow(promptHint)
                return
            }
            autoRearmCount += 1
            var rearmed = false
            val trigger = {
                if (!rearmed && !isFinishing && !showMorePanel) {
                    rearmed = true
                    startVoiceCapture()
                }
            }
            ShowhowService.speakNow(promptHint) {
                runOnUiThread { trigger() }
            }
            scope.launch {
                delay(fallbackDelayMs)
                trigger()
            }
        }

        fun acceptPendingSuggestion(suggestion: RouteResult.Suggest) {
            pendingSuggestion = null
            recorder.requestStop()
            ShowhowService.stopSpeaking()
            feedbackIsError = false
            feedbackBanner = getString(R.string.sheet_understood, suggestion.goal)
            if (ShowhowService.startPlannerGoal(suggestion.goal)) {
                finish()
            } else {
                showServiceOffWarning = true
                isRouting = false
            }
        }

        fun declinePendingSuggestion() {
            pendingSuggestion = null
            recorder.requestStop()
            ShowhowService.stopSpeaking()
            feedbackIsError = false
            feedbackBanner = null
            heardText = null
        }

        fun routeText(rawInput: String, fromVoice: Boolean) {
            val raw = rawInput.trim()
            if (raw.isEmpty() || isRouting) return

            // If we're waiting for consent on a diagnostic suggestion, check Yes/No locally first.
            val pending = pendingSuggestion
            if (pending != null) {
                when (VoiceCommands.classifyConsent(raw)) {
                    ConsentReply.YES -> {
                        acceptPendingSuggestion(pending)
                        return
                    }
                    ConsentReply.NO -> {
                        declinePendingSuggestion()
                        return
                    }
                    ConsentReply.OTHER -> {
                        pendingSuggestion = null
                    }
                }
            }

            // Instant voice commands (stop / done / repeat) without a network round-trip.
            if (fromVoice) {
                when (VoiceCommands.classify(raw)) {
                    MidSessionCommand.Stop -> {
                        ShowhowService.stopSession()
                        finish()
                        return
                    }
                    MidSessionCommand.Repeat -> {
                        if (ShowhowService.isSessionActive) {
                            ShowhowService.repeatLastHint()
                            finish()
                            return
                        }
                    }
                    is MidSessionCommand.Utterance -> Unit
                }
            }

            isRouting = true
            feedbackIsError = false
            feedbackBanner = getString(R.string.sheet_thinking)
            scope.launch {
                val router = IntentRouter(
                    resilient = ModelRegistry.newResilient(),
                    refusalHint = refusalHint,
                    unclearHint = unclearHint,
                    langProvider = { Prefs.currentLang },
                )
                when (val result = router.route(raw)) {
                    is RouteResult.OpenGoal -> {
                        feedbackIsError = false
                        feedbackBanner = getString(R.string.sheet_understood, result.goal)
                        delay(450L)
                        if (ShowhowService.startPlannerGoal(result.goal)) {
                            finish()
                        } else {
                            showServiceOffWarning = true
                            isRouting = false
                        }
                    }
                    is RouteResult.Suggest -> {
                        pendingSuggestion = result
                        feedbackIsError = false
                        feedbackBanner = null
                        isRouting = false
                        if (fromVoice) {
                            autoRearmCount = 0
                            scheduleVoiceRearm(result.reply, fallbackDelayMs = 8_500L)
                        } else {
                            ShowhowService.speakNow(result.reply)
                        }
                    }
                    is RouteResult.Refuse -> {
                        feedbackIsError = true
                        feedbackBanner = result.hint.textFor(Prefs.currentLang)
                        isRouting = false
                        ShowhowService.speakNow(result.hint)
                    }
                    is RouteResult.Unclear -> {
                        feedbackIsError = true
                        feedbackBanner = result.hint.textFor(Prefs.currentLang)
                        isRouting = false
                        if (fromVoice) {
                            scheduleVoiceRearm(result.hint)
                        } else {
                            ShowhowService.speakNow(result.hint)
                        }
                    }
                }
            }
        }

        startVoiceCapture = {
            if (isRecording) {
                recorder.requestStop()
            } else if (!isTranscribing && !isRouting) {
                ShowhowService.stopSpeaking()
                isRecording = true
                liveLevel = 0.08f
                heardText = null
                feedbackBanner = null
                feedbackIsError = false
                voiceJob?.cancel()
                voiceJob = scope.launch {
                    val audio = recorder.recordUtterance(
                        onLevel = { rms ->
                            // Normalize typical speech RMS (~0.01..0.25) smoothly into [0.05..1.0].
                            val scaled = ((rms * 6.5f).coerceIn(0.05f, 1.0f))
                            liveLevel = scaled
                        },
                    )
                    isRecording = false
                    liveLevel = 0f
                    if (audio == null) {
                        if (!isFinishing && !showMorePanel) {
                            feedbackIsError = true
                            feedbackBanner = getString(R.string.sheet_stt_error)
                            scheduleVoiceRearm(unclearHint)
                        }
                        return@launch
                    }
                    isTranscribing = true
                    val sttResult = audio.use { pcm ->
                        VoiceRegistry.buildStt(this@ListenSheetActivity)
                            .transcribe(pcm, langHint = Prefs.currentLang.bcp47)
                    }
                    isTranscribing = false
                    when (sttResult) {
                        is SttResult.Ok -> {
                            heardText = sttResult.text
                            routeText(sttResult.text, fromVoice = true)
                        }
                        is SttResult.Error -> {
                            feedbackIsError = true
                            feedbackBanner = getString(R.string.sheet_stt_error)
                            scheduleVoiceRearm(unclearHint)
                        }
                    }
                }
            }
        }

        // 1-tap voice-first: auto-start listening immediately when the floating pill opens.
        LaunchedEffect(micGranted) {
            if (micGranted && !autoStartedOnce && !showMorePanel) {
                autoStartedOnce = true
                delay(120L)
                startVoiceCapture()
            }
        }

        if (pendingStartRecording && micGranted) {
            pendingStartRecording = false
            startVoiceCapture()
        }

        val primaryLine = when {
            feedbackBanner != null -> feedbackBanner!!
            heardText != null -> stringResource(R.string.sheet_you_said, heardText!!)
            isRecording -> stringResource(R.string.sheet_speak_prompt)
            isTranscribing -> stringResource(R.string.sheet_transcribing)
            isRouting -> stringResource(R.string.sheet_thinking)
            !micGranted -> stringResource(R.string.sheet_status_need_permission)
            else -> stringResource(R.string.sheet_status_ready)
        }
        val micDescription = stringResource(R.string.mic_description)

        // Subtle scrim: tapping outside dismisses cleanly back to the underlying app.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.14f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        recorder.requestStop()
                        ShowhowService.stopSpeaking()
                        finish()
                    },
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Diagnostic suggestion + consent card (spoken + voice-rearmed + tappable Yes/No)
                val activeSuggestion = pendingSuggestion
                AnimatedVisibility(visible = activeSuggestion != null) {
                    if (activeSuggestion != null) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = ShowhowColors.IvoryBg,
                            border = BorderStroke(1.5.dp, ShowhowColors.TealAccent),
                            shadowElevation = 6.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = activeSuggestion.reply.textFor(Prefs.currentLang),
                                    color = ShowhowColors.DeepSlate,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Button(
                                        onClick = { acceptPendingSuggestion(activeSuggestion) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = ShowhowColors.TealAccent,
                                            contentColor = Color.White,
                                        ),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp),
                                    ) {
                                        Text(
                                            text = Hint(
                                                hi = "हाँ, दिखाइए",
                                                en = "Yes, show me",
                                                mr = "हो, दाखवा",
                                                ta = "ஆம், காட்டு",
                                                te = "అవును, చూపించు",
                                                kn = "ಹೌದು, ತೋರಿಸಿ",
                                                ml = "അതെ, കാണിക്കൂ",
                                                bn = "হ্যাঁ, দেখান",
                                                gu = "હા, બતાવો",
                                                pa = "ਹਾਂ, ਦਿਖਾਓ",
                                                or = "ହଁ, ଦେଖାନ୍ତୁ",
                                            ).textFor(Prefs.currentLang),
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { declinePendingSuggestion() },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(0.75f)
                                            .heightIn(min = 48.dp),
                                    ) {
                                        Text(
                                            text = Hint(
                                                hi = "नहीं",
                                                en = "No",
                                                mr = "नाही",
                                                ta = "இல்லை",
                                                te = "వద్దు",
                                                kn = "ಬೇಡ",
                                                ml = "വേണ്ട",
                                                bn = "না",
                                                gu = "ના",
                                                pa = "ਨਹੀਂ",
                                                or = "ନା",
                                            ).textFor(Prefs.currentLang),
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Optional compact utility drawer (Type, Active Stop / Repeat)
                AnimatedVisibility(visible = showMorePanel || showServiceOffWarning || (!micGranted && micPermanentlyDenied)) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = ShowhowColors.IvoryBg,
                        border = BorderStroke(1.dp, ShowhowColors.CardBorder),
                        shadowElevation = 6.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (showServiceOffWarning) {
                                Text(
                                    text = stringResource(R.string.sheet_service_off_guidance, appName),
                                    color = ShowhowColors.CoralError,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Button(
                                    onClick = ::openAccessibilitySettings,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(stringResource(R.string.open_accessibility_settings))
                                }
                            }

                            if (!micGranted && micPermanentlyDenied) {
                                Button(
                                    onClick = ::openAppSettings,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(stringResource(R.string.open_app_settings))
                                }
                            }

                            if (showMorePanel) {
                                if (ShowhowService.isSessionActive) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Button(
                                            onClick = {
                                                ShowhowService.repeatLastHint()
                                                finish()
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = ShowhowColors.IndigoPrimary,
                                                contentColor = Color.White,
                                            ),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text(stringResource(R.string.sheet_say_again_button), maxLines = 1)
                                        }
                                        Button(
                                            onClick = {
                                                ShowhowService.stopSession()
                                                finish()
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = ShowhowColors.CoralError,
                                                contentColor = Color.White,
                                            ),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text(stringResource(R.string.sheet_stop_button), maxLines = 1)
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = queryText,
                                        onValueChange = { queryText = it },
                                        placeholder = { Text(stringResource(R.string.sheet_type_placeholder)) },
                                        singleLine = true,
                                        enabled = !isRouting,
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                        keyboardActions = KeyboardActions(
                                            onSend = {
                                                if (queryText.isNotBlank()) routeText(queryText, fromVoice = false)
                                            },
                                        ),
                                        modifier = Modifier.weight(1f),
                                    )
                                    Button(
                                        onClick = { routeText(queryText, fromVoice = false) },
                                        enabled = queryText.isNotBlank() && !isRouting,
                                        shape = RoundedCornerShape(12.dp),
                                    ) {
                                        Text(stringResource(R.string.sheet_send))
                                    }
                                }
                            }
                        }
                    }
                }

                // Minimal floating voice bar
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = ShowhowColors.IndigoDark,
                    border = BorderStroke(
                        width = 2.dp,
                        color = when {
                            feedbackIsError -> ShowhowColors.AmberWarn
                            isRecording -> ShowhowColors.TealBright
                            else -> ShowhowColors.TealAccent.copy(alpha = 0.7f)
                        },
                    ),
                    shadowElevation = 10.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Live fluctuating waveform (tap to start/stop listening)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (isRecording) ShowhowColors.TealAccent.copy(alpha = 0.22f)
                                    else Color.White.copy(alpha = 0.1f),
                                )
                                .semantics { contentDescription = micDescription }
                                .clickable(role = Role.Button) {
                                    if (micGranted) {
                                        autoRearmCount = 0
                                        startVoiceCapture()
                                    } else if (micPermanentlyDenied) {
                                        openAppSettings()
                                    } else {
                                        askMic.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            VoiceWaveformBars(
                                active = isRecording,
                                thinking = isTranscribing || isRouting,
                                level = liveLevel,
                            )
                        }

                        // Compact single/two-line status & transcript
                        Text(
                            text = primaryLine,
                            color = if (feedbackIsError) ShowhowColors.AmberSoft else Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )

                        // Minimal utility toggle (Type / Session controls)
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (showMorePanel) ShowhowColors.TealBright
                                    else Color.White.copy(alpha = 0.12f),
                                )
                                .clickable {
                                    showMorePanel = !showMorePanel
                                    if (showMorePanel && isRecording) recorder.requestStop()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "⋯",
                                color = if (showMorePanel) ShowhowColors.DeepSlate else Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }

                        // Close pill
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.12f))
                                .clickable {
                                    recorder.requestStop()
                                    ShowhowService.stopSpeaking()
                                    finish()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "✕",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun VoiceWaveformBars(
        active: Boolean,
        thinking: Boolean,
        level: Float,
    ) {
        val infinite = rememberInfiniteTransition(label = "wave")
        val phase by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 6.283185f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900),
                repeatMode = RepeatMode.Restart,
            ),
            label = "wavePhase",
        )
        val weights = remember { listOf(0.45f, 0.78f, 1.0f, 0.85f, 0.95f, 0.65f, 0.42f) }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.height(26.dp),
        ) {
            weights.forEachIndexed { i, w ->
                val wave = kotlin.math.sin((phase + i * 0.9f).toDouble()).toFloat() * 0.5f + 0.5f
                val targetDp = when {
                    active -> (6f + (level.coerceIn(0.08f, 1f) * 18f * w * (0.65f + 0.35f * wave))).dp
                    thinking -> (6f + 10f * wave * w).dp
                    else -> (5f + 4f * w).dp
                }
                val barHeight by animateDpAsState(
                    targetValue = targetDp,
                    animationSpec = tween(durationMillis = 75),
                    label = "bar$i",
                )
                Box(
                    modifier = Modifier
                        .width(3.5.dp)
                        .height(barHeight)
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            when {
                                active -> ShowhowColors.TealBright
                                thinking -> ShowhowColors.IndigoSoft
                                else -> Color.White.copy(alpha = 0.65f)
                            },
                        ),
                )
            }
        }
    }

    companion object {
        private const val MAX_AUTO_REARMS = 3
    }
}
