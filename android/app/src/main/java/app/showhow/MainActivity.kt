package app.showhow

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showhow.model.ModelRegistry
import app.showhow.ui.activity.ActivityTab
import app.showhow.ui.home.HomeTab
import app.showhow.ui.settings.SettingsTab

private enum class MainTab(val iconGlyph: String, val labelRes: Int) {
    HOME("⌂", R.string.nav_home),
    ACTIVITY("◷", R.string.nav_activity),
    SETTINGS("⚙", R.string.nav_settings),
}

class MainActivity : ComponentActivity() {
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

        val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val setupStep = SetupRouter.entryStep(
            serviceConnected = ShowhowService.isConnected,
            micGranted = micGranted,
            hasSavedLanguage = Prefs.hasSavedLanguage(this),
        )
        if (setupStep != null) {
            startActivity(SetupActivity.intent(this, setupStep))
            finish()
            return
        }

        setContent {
            ShowhowTheme {
                MainShell()
            }
        }
    }

    override fun onPause() {
        ShowhowService.stopSpeaking()
        super.onPause()
    }

    @Composable
    private fun MainShell() {
        var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
        var tourStep by rememberSaveable { mutableIntStateOf(-1) }
        val activeTab = MainTab.entries[selectedTabIndex]
        val appName = stringResource(R.string.app_name)

        val tourTexts = listOf(
            stringResource(R.string.tour_step_1, appName),
            stringResource(R.string.tour_step_3, appName),
            stringResource(R.string.tour_step_4, appName),
        )

        fun speakTourStep(stepIdx: Int) {
            val text = tourTexts.getOrNull(stepIdx) ?: return
            ShowhowService.speakNow(Hint(hi = text, en = text))
        }

        fun goToTourStep(stepIdx: Int) {
            if (stepIdx !in tourTexts.indices) {
                tourStep = -1
                ShowhowService.stopSpeaking()
                return
            }
            tourStep = stepIdx
            selectedTabIndex = when (stepIdx) {
                0 -> MainTab.HOME.ordinal
                1 -> MainTab.ACTIVITY.ordinal
                else -> MainTab.SETTINGS.ordinal
            }
            speakTourStep(stepIdx)
        }

        DisposableEffect(Unit) {
            onDispose { ShowhowService.stopSpeaking() }
        }

        Scaffold(
            containerColor = ShowhowColors.IvoryBg,
            topBar = {
                TopHeader(
                    appName = appName,
                    isConnected = ShowhowService.isConnected,
                    onLanguageClick = {
                        tourStep = -1
                        ShowhowService.stopSpeaking()
                        startActivity(SetupActivity.intent(this@MainActivity, SetupStep.LANGUAGE))
                    },
                )
            },
            bottomBar = {
                Column(modifier = Modifier.navigationBarsPadding()) {
                    if (tourStep in tourTexts.indices) {
                        VoiceTourBanner(
                            stepIndex = tourStep,
                            totalSteps = tourTexts.size,
                            text = tourTexts[tourStep],
                            onReplay = { speakTourStep(tourStep) },
                            onNext = { goToTourStep(tourStep + 1) },
                            onClose = { goToTourStep(-1) },
                        )
                    }
                    NavigationBar(
                        containerColor = ShowhowColors.CardSurface,
                        tonalElevation = 0.dp,
                    ) {
                        MainTab.entries.forEachIndexed { idx, tab ->
                            val selected = idx == selectedTabIndex
                            NavigationBarItem(
                                selected = selected,
                                onClick = { selectedTabIndex = idx },
                                icon = {
                                    Text(
                                        text = tab.iconGlyph,
                                        fontSize = 20.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(tab.labelRes),
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = ShowhowColors.IndigoPrimary,
                                    selectedTextColor = ShowhowColors.IndigoPrimary,
                                    indicatorColor = ShowhowColors.IndigoSoft,
                                    unselectedIconColor = ShowhowColors.MutedSlate,
                                    unselectedTextColor = ShowhowColors.MutedSlate,
                                ),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                when (activeTab) {
                    MainTab.HOME -> HomeTab(
                        appName = appName,
                        isConnected = ShowhowService.isConnected,
                        recentAction = ActionLog.entries.firstOrNull(),
                        totalActionsCount = ActionLog.entries.size,
                        highlightedStep = tourStep,
                        onPrimaryAction = {
                            if (ShowhowService.isConnected) {
                                startActivity(Intent(this@MainActivity, ListenSheetActivity::class.java))
                            } else {
                                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }
                        },
                        onStartVoiceTour = { goToTourStep(0) },
                        onOpenActivity = { selectedTabIndex = MainTab.ACTIVITY.ordinal },
                        onOpenSends = { startActivity(Intent(this@MainActivity, SendsActivity::class.java)) },
                    )
                    MainTab.ACTIVITY -> ActivityTab(
                        appName = appName,
                        entries = ActionLog.entries,
                        highlighted = tourStep == 1,
                        onClear = { ActionLog.clear() },
                        onOpenSends = { startActivity(Intent(this@MainActivity, SendsActivity::class.java)) },
                    )
                    MainTab.SETTINGS -> SettingsTab(
                        context = this@MainActivity,
                        appName = appName,
                        currentLang = Prefs.currentLang,
                        speakHints = ShowhowService.speakHints,
                        liveCallMode = ShowhowService.liveCallMode,
                        hindiTtsAvailable = ShowhowService.hindiTtsAvailable,
                        highlighted = tourStep == 2,
                        onSpeakHintsChange = { Prefs.setSpeakHints(this@MainActivity, it) },
                        onLiveCallModeChange = { Prefs.setLiveCallMode(this@MainActivity, it) },
                        onOpenLanguage = {
                            startActivity(SetupActivity.intent(this@MainActivity, SetupStep.LANGUAGE))
                        },
                        onOpenAccessibility = {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        onOpenSends = {
                            startActivity(Intent(this@MainActivity, SendsActivity::class.java))
                        },
                        onOpenSetup = {
                            startActivity(SetupActivity.intent(this@MainActivity, SetupStep.LANGUAGE))
                        },
                    )
                }
            }
        }
    }

    @Composable
    private fun VoiceTourBanner(
        stepIndex: Int,
        totalSteps: Int,
        text: String,
        onReplay: () -> Unit,
        onNext: () -> Unit,
        onClose: () -> Unit,
    ) {
        Surface(
            color = ShowhowColors.IndigoDark,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = ShowhowColors.TealBright,
                    ) {
                        Text(
                            text = stringResource(R.string.tour_badge, stepIndex + 1, totalSteps),
                            color = ShowhowColors.DeepSlate,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    TextButton(onClick = onClose) {
                        Text(stringResource(R.string.tour_skip), color = Color.White.copy(alpha = 0.85f))
                    }
                }
                Text(
                    text = text,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onReplay,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.tour_replay), color = Color.White)
                    }
                    Button(
                        onClick = onNext,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ShowhowColors.TealBright,
                            contentColor = ShowhowColors.DeepSlate,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = stringResource(if (stepIndex + 1 < totalSteps) R.string.tour_next else R.string.tour_done),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun TopHeader(
        appName: String,
        isConnected: Boolean,
        onLanguageClick: () -> Unit,
    ) {
        Surface(
            color = ShowhowColors.CardSurface,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, ShowhowColors.CardBorder),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = appName,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = ShowhowColors.DeepSlate,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (isConnected) ShowhowColors.TealAccent else ShowhowColors.CoralError),
                        )
                        Text(
                            text = stringResource(if (isConnected) R.string.status_on else R.string.status_off),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isConnected) ShowhowColors.TealDark else ShowhowColors.CoralError,
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = ShowhowColors.IndigoSoft,
                    border = BorderStroke(1.dp, ShowhowColors.IndigoPrimary.copy(alpha = 0.25f)),
                    modifier = Modifier.clickable(onClick = onLanguageClick),
                ) {
                    Text(
                        text = "${Prefs.currentLang.nativeLabel} ▾",
                        color = ShowhowColors.IndigoDark,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}
