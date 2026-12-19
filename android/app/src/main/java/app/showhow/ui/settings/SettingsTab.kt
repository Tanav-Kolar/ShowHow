package app.showhow.ui.settings

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.showhow.AppLang
import app.showhow.BuildConfig
import app.showhow.Prefs
import app.showhow.R
import app.showhow.ShowhowColors
import app.showhow.diagnostics.DebugPanel
import app.showhow.diagnostics.DiagnosticsProvider
import app.showhow.model.ModelRegistry
import app.showhow.net.Egress
import app.showhow.ui.SectionCard
import app.showhow.ui.SettingToggleRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsTab(
    context: Context,
    appName: String,
    currentLang: AppLang,
    speakHints: Boolean,
    liveCallMode: Boolean,
    hindiTtsAvailable: Boolean,
    highlighted: Boolean,
    onSpeakHintsChange: (Boolean) -> Unit,
    onLiveCallModeChange: (Boolean) -> Unit,
    onOpenLanguage: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenSends: () -> Unit,
    onOpenSetup: () -> Unit,
) {
    var showDebug by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = ShowhowColors.DeepSlate,
        )

        SectionCard(
            title = stringResource(R.string.settings_voice_section),
            highlighted = highlighted,
        ) {
            SettingToggleRow(
                title = stringResource(R.string.main_speak_hints),
                subtitle = stringResource(R.string.settings_speak_sub, currentLang.nativeLabel),
                checked = speakHints,
                onCheckedChange = onSpeakHintsChange,
            )
            HorizontalDivider(color = ShowhowColors.CardBorder)
            SettingToggleRow(
                title = stringResource(R.string.main_live_call_mode),
                subtitle = stringResource(R.string.settings_live_call_sub),
                checked = liveCallMode,
                onCheckedChange = onLiveCallModeChange,
            )
            HorizontalDivider(color = ShowhowColors.CardBorder)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenLanguage)
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_lang_label),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = ShowhowColors.DeepSlate,
                    )
                    Text(
                        text = "${currentLang.nativeLabel} (${currentLang.englishName})",
                        style = MaterialTheme.typography.bodySmall,
                        color = ShowhowColors.MutedSlate,
                    )
                }
                Text(
                    text = stringResource(R.string.settings_change_btn),
                    color = ShowhowColors.IndigoPrimary,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (!hindiTtsAvailable) {
                Text(
                    text = stringResource(R.string.main_hindi_tts_missing),
                    style = MaterialTheme.typography.bodySmall,
                    color = ShowhowColors.CoralError,
                )
            }
        }

        SectionCard(title = "Server connection") {
            var serverUrlInput by rememberSaveable { mutableStateOf(Egress.baseUrl) }
            var serverStatus by remember { mutableStateOf<String?>(null) }
            var serverStatusError by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()

            OutlinedTextField(
                value = serverUrlInput,
                onValueChange = { serverUrlInput = it },
                label = { Text("Server URL") },
                placeholder = {
                    Text(if (BuildConfig.DEBUG) "http://127.0.0.1:8000" else "https://your-server.example")
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = {
                    if (!Prefs.setServerUrl(context, serverUrlInput)) {
                        serverStatusError = true
                        serverStatus = if (BuildConfig.DEBUG) {
                            "Enter a valid http:// or https:// URL"
                        } else {
                            "Enter a valid https:// URL"
                        }
                    } else {
                        serverUrlInput = Egress.baseUrl
                        serverStatusError = false
                        serverStatus = "Checking server…"
                        scope.launch {
                            val fetched = withContext(Dispatchers.IO) { ModelRegistry.refreshProviders() }
                            if (fetched.isNotEmpty()) {
                                val count = ModelRegistry.availableLanguages().size
                                val noun = if (count == 1) "language" else "languages"
                                serverStatusError = false
                                serverStatus = "Connected — $count $noun available"
                            } else {
                                serverStatusError = true
                                serverStatus = "Saved, but could not reach server"
                            }
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text("Save & check", fontWeight = FontWeight.SemiBold)
            }
            if (serverStatus != null) {
                Text(
                    text = serverStatus!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (serverStatusError) ShowhowColors.CoralError else ShowhowColors.TealDark,
                )
            }
            Text(
                text = "API keys stay on your server (server/.env), never inside this app.",
                style = MaterialTheme.typography.bodySmall,
                color = ShowhowColors.MutedSlate,
            )
        }

        SectionCard(title = stringResource(R.string.settings_perm_section)) {
            OutlinedButton(
                onClick = onOpenAccessibility,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.open_accessibility_settings), fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = onOpenSends,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.what_sends_button, appName), fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = onOpenSetup,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.main_setup_button), fontWeight = FontWeight.SemiBold)
            }
            Text(
                text = stringResource(R.string.setup_both_toggles_note, appName),
                style = MaterialTheme.typography.bodySmall,
                color = ShowhowColors.MutedSlate,
            )
            Text(
                text = stringResource(R.string.restricted_settings_note),
                style = MaterialTheme.typography.bodySmall,
                color = ShowhowColors.MutedSlate,
            )
        }

        if (DiagnosticsProvider.hasDebugPanel) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = ShowhowColors.CardSurface,
                border = BorderStroke(1.dp, ShowhowColors.CardBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showDebug = !showDebug },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.debug_section),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = ShowhowColors.DeepSlate,
                        )
                        Text(
                            text = if (showDebug) "Hide ▴" else "Expand ▾",
                            color = ShowhowColors.IndigoPrimary,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (showDebug) {
                        HorizontalDivider(color = ShowhowColors.CardBorder)
                        DebugPanel(context = context)
                    }
                }
            }
        }
    }
}
