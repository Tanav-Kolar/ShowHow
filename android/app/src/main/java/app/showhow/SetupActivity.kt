package app.showhow

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showhow.model.ModelRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Minimal 3-screen onboarding:
 * 1. Language (server-driven from connected providers, falling back to bundled presets offline)
 * 2. Permissions (Accessibility + Microphone, live status, conditional restricted-settings help)
 * 3. Ready (two ways to summon Showhow + live "try it" toast)
 */
class SetupActivity : ComponentActivity() {
    companion object {
        const val EXTRA_INITIAL_STEP = "initial_step"

        /** True while Screen 3 (Ready) is visible so ListenSheetActivity can show the "Well done!" toast. */
        @Volatile
        var isOnReadyScreen: Boolean = false
            private set

        fun intent(context: Context, initialStep: SetupStep = SetupStep.LANGUAGE): Intent {
            return Intent(context, SetupActivity::class.java).apply {
                putExtra(EXTRA_INITIAL_STEP, initialStep.name)
            }
        }
    }

    private var micGranted by mutableStateOf(false)
    private var micPermanentlyDenied by mutableStateOf(false)

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
        micPermanentlyDenied = !granted && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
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
        micGranted = hasMicPermission()

        val initialName = intent.getStringExtra(EXTRA_INITIAL_STEP) ?: SetupStep.LANGUAGE.name
        setContent {
            ShowhowTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = ShowhowColors.IvoryBg,
                ) {
                    SetupFlow(initialStepName = initialName)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        micGranted = hasMicPermission()
        if (micGranted) micPermanentlyDenied = false
    }

    override fun onPause() {
        isOnReadyScreen = false
        super.onPause()
    }

    private fun hasMicPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun openAccessibilitySettings() {
        val component = ComponentName(packageName, ShowhowService::class.java.name).flattenToString()
        val targeted = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            val bundle = Bundle().apply { putString(":settings:fragment_args_key", component) }
            putExtra(":settings:fragment_args_key", component)
            putExtra(":settings:show_fragment_args", bundle)
        }
        try {
            startActivity(targeted)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    private fun openAppSettings() {
        startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            ),
        )
    }

    private fun openTtsSettings() {
        try {
            startActivity(Intent("com.android.settings.TTS_SETTINGS"))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun finishToMain() {
        isOnReadyScreen = false
        Prefs.setOnboardingCompleted(this, true)
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
        )
        finish()
    }

    @Composable
    private fun SetupFlow(initialStepName: String) {
        var stepName by rememberSaveable { mutableStateOf(initialStepName) }
        var triedAccessibility by rememberSaveable { mutableStateOf(false) }
        val step = remember(stepName) {
            runCatching { SetupStep.valueOf(stepName) }.getOrDefault(SetupStep.LANGUAGE)
        }
        val serviceConnected = ShowhowService.isConnected

        LaunchedEffect(step, serviceConnected, micGranted) {
            if (step == SetupStep.PERMISSIONS && SetupRouter.isReady(serviceConnected, micGranted)) {
                Prefs.setOnboardingCompleted(this@SetupActivity, true)
                delay(600L)
                stepName = SetupStep.READY.name
            }
        }

        DisposableEffect(step) {
            isOnReadyScreen = (step == SetupStep.READY)
            onDispose {
                if (step == SetupStep.READY) isOnReadyScreen = false
            }
        }

        when (step) {
            SetupStep.LANGUAGE -> LanguageScreen(
                selected = Prefs.currentLang,
                onSelect = { lang ->
                    stepName = SetupStep.PERMISSIONS.name
                    val prev = Prefs.currentLang
                    Prefs.setLanguage(this@SetupActivity, lang)
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && prev != lang) {
                        recreate()
                    }
                },
            )
            SetupStep.PERMISSIONS -> {
                BackHandler { stepName = SetupStep.LANGUAGE.name }
                PermissionsScreen(
                    serviceConnected = serviceConnected,
                    micGranted = micGranted,
                    micPermanentlyDenied = micPermanentlyDenied,
                    showRestrictedHelp = triedAccessibility && !serviceConnected && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
                    onOpenAccessibility = {
                        triedAccessibility = true
                        openAccessibilitySettings()
                    },
                    onRequestMic = {
                        if (micPermanentlyDenied) {
                            openAppSettings()
                        } else {
                            askMic.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onOpenAppInfo = ::openAppSettings,
                    onOpenSends = { startActivity(Intent(this@SetupActivity, SendsActivity::class.java)) },
                )
            }
            SetupStep.READY -> ReadyScreen(
                onStart = ::finishToMain,
                onOpenTts = ::openTtsSettings,
            )
        }
    }

    @Composable
    private fun LanguageScreen(
        selected: AppLang,
        onSelect: (AppLang) -> Unit,
    ) {
        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) { ModelRegistry.refreshProviders() }
        }
        val hasServer = ModelRegistry.serverProviders.isNotEmpty()
        val languages = ModelRegistry.availableLanguages()
        val subtitle = if (hasServer) {
            val noun = if (languages.size == 1) "language" else "languages"
            "${languages.size} $noun from connected server"
        } else {
            "App UI presets · connects to server for provider support"
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 2.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(ShowhowColors.IndigoSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("🌐", fontSize = 22.sp)
                }
                Column {
                    Text(
                        text = "Choose your language",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = ShowhowColors.DeepSlate,
                    )
                    Text(
                        text = subtitle,
                        fontSize = 14.sp,
                        color = ShowhowColors.MutedSlate,
                    )
                }
            }

            Spacer(Modifier.height(2.dp))

            languages.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    pair.forEach { lang ->
                        val isSelected = lang == selected
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 72.dp)
                                .semantics { contentDescription = "${lang.nativeLabel}, ${lang.englishName}" }
                                .clickable(role = Role.Button) { onSelect(lang) },
                            shape = RoundedCornerShape(16.dp),
                            color = if (isSelected) ShowhowColors.IndigoSoft else ShowhowColors.CardSurface,
                            border = BorderStroke(
                                width = if (isSelected) 2.dp else 1.5.dp,
                                color = if (isSelected) ShowhowColors.IndigoPrimary else ShowhowColors.CardBorder,
                            ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            if (isSelected) ShowhowColors.IndigoPrimary else ShowhowColors.TealSoft,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = lang.shortBadge,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) Color.White else ShowhowColors.TealDark,
                                        maxLines = 1,
                                    )
                                }
                                Column(
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.Start,
                                ) {
                                    Text(
                                        text = lang.nativeLabel,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) ShowhowColors.IndigoPrimary else ShowhowColors.DeepSlate,
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = if (hasServer && !ModelRegistry.serverSupportsTts(lang)) {
                                            "${lang.englishName} · on-device voice"
                                        } else {
                                            lang.englishName
                                        },
                                        fontSize = 13.sp,
                                        color = ShowhowColors.MutedSlate,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    if (pair.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }

    @Composable
    private fun PermissionsScreen(
        serviceConnected: Boolean,
        micGranted: Boolean,
        micPermanentlyDenied: Boolean,
        showRestrictedHelp: Boolean,
        onOpenAccessibility: () -> Unit,
        onRequestMic: () -> Unit,
        onOpenAppInfo: () -> Unit,
        onOpenSends: () -> Unit,
    ) {
        val appName = stringResource(R.string.app_name)
        var restrictedExpanded by rememberSaveable { mutableStateOf(false) }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.setup_permissions_title),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = ShowhowColors.DeepSlate,
            )

            // Card 1: Screen guidance (Accessibility)
            PermissionCard(
                icon = "👆",
                title = stringResource(R.string.setup_screen_title),
                why = stringResource(R.string.setup_screen_why, appName),
                isOn = serviceConnected,
                buttonLabel = stringResource(R.string.open_accessibility_settings),
                footnote = stringResource(R.string.setup_both_switches),
                onAction = onOpenAccessibility,
            )

            // Conditional restricted-settings help (Android 13+, only after failed return)
            if (showRestrictedHelp) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = ShowhowColors.AmberSoft,
                    border = BorderStroke(1.5.dp, ShowhowColors.AmberWarn),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) { restrictedExpanded = !restrictedExpanded },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.setup_restricted_title),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = ShowhowColors.DeepSlate,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = if (restrictedExpanded) "▲" else "▼",
                                fontSize = 16.sp,
                                color = ShowhowColors.DeepSlate,
                            )
                        }
                        if (restrictedExpanded) {
                            Text(
                                text = stringResource(R.string.setup_restricted_steps),
                                fontSize = 16.sp,
                                color = ShowhowColors.DeepSlate,
                                lineHeight = 22.sp,
                            )
                            OutlinedButton(
                                onClick = onOpenAppInfo,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.open_app_settings),
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            // Card 2: Microphone
            PermissionCard(
                icon = "🎤",
                title = stringResource(R.string.setup_mic_title),
                why = stringResource(R.string.setup_mic_why),
                isOn = micGranted,
                buttonLabel = stringResource(
                    if (micPermanentlyDenied) R.string.open_app_settings else R.string.setup_mic_button,
                ),
                footnote = null,
                onAction = onRequestMic,
            )

            Spacer(Modifier.weight(1f, fill = false))

            TextButton(
                onClick = onOpenSends,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text(
                    text = stringResource(R.string.what_sends_button, appName),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ShowhowColors.IndigoPrimary,
                )
            }
        }
    }

    @Composable
    private fun PermissionCard(
        icon: String,
        title: String,
        why: String,
        isOn: Boolean,
        buttonLabel: String,
        footnote: String?,
        onAction: () -> Unit,
    ) {
        val statusText = stringResource(if (isOn) R.string.setup_status_on else R.string.setup_status_off)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = ShowhowColors.CardSurface,
            border = BorderStroke(
                width = if (isOn) 2.dp else 1.5.dp,
                color = if (isOn) ShowhowColors.TealAccent else ShowhowColors.CardBorder,
            ),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(icon, fontSize = 24.sp)
                        Text(
                            text = title,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = ShowhowColors.DeepSlate,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (isOn) ShowhowColors.TealSoft else ShowhowColors.AmberSoft,
                        modifier = Modifier.semantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription = "$title: $statusText"
                        },
                    ) {
                        Text(
                            text = if (isOn) "✓ $statusText" else statusText,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isOn) ShowhowColors.TealDark else ShowhowColors.AmberWarn,
                        )
                    }
                }

                Text(
                    text = why,
                    fontSize = 18.sp,
                    lineHeight = 24.sp,
                    color = ShowhowColors.MutedSlate,
                )

                if (!isOn) {
                    Button(
                        onClick = onAction,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ShowhowColors.IndigoPrimary,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text(
                            text = buttonLabel,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (!footnote.isNullOrBlank()) {
                        Text(
                            text = footnote,
                            fontSize = 16.sp,
                            color = ShowhowColors.MutedSlate,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun ReadyScreen(
        onStart: () -> Unit,
        onOpenTts: () -> Unit,
    ) {
        val showOfflineTtsNote = !ShowhowService.hindiTtsAvailable && Prefs.currentLang != AppLang.EN

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(CircleShape)
                    .background(ShowhowColors.TealSoft),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "✓",
                    fontSize = 48.sp,
                    fontWeight = FontWeight.Bold,
                    color = ShowhowColors.TealDark,
                )
            }

            Text(
                text = stringResource(R.string.setup_ready_title),
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                color = ShowhowColors.DeepSlate,
                textAlign = TextAlign.Center,
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = ShowhowColors.CardSurface,
                border = BorderStroke(1.5.dp, ShowhowColors.CardBorder),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(ShowhowColors.IndigoSoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("🔉×3", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = ShowhowColors.IndigoPrimary)
                        }
                        Text(
                            text = stringResource(R.string.setup_way_volume),
                            fontSize = 20.sp,
                            lineHeight = 26.sp,
                            color = ShowhowColors.DeepSlate,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(ShowhowColors.TealSoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("🎤", fontSize = 24.sp)
                        }
                        Text(
                            text = stringResource(R.string.setup_way_button),
                            fontSize = 20.sp,
                            lineHeight = 26.sp,
                            color = ShowhowColors.DeepSlate,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (showOfflineTtsNote) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = ShowhowColors.IndigoSoft,
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.setup_offline_tts_note),
                            fontSize = 16.sp,
                            color = ShowhowColors.DeepSlate,
                        )
                        TextButton(onClick = onOpenTts) {
                            Text(
                                text = stringResource(R.string.setup_open_tts_settings),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = ShowhowColors.IndigoPrimary,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.weight(1f, fill = false))

            Button(
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().heightIn(min = 68.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ShowhowColors.IndigoPrimary,
                    contentColor = Color.White,
                ),
            ) {
                Text(
                    text = stringResource(R.string.setup_start_button),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
