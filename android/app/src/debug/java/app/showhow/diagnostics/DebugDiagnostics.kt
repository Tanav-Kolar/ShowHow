package app.showhow.diagnostics

import android.content.Context
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.showhow.CaptureLog
import app.showhow.R
import app.showhow.ScreenSnapshot
import app.showhow.StepDecision
import app.showhow.TreeDump
import app.showhow.UiInteraction
import app.showhow.model.ModelRegistry
import app.showhow.model.OnDeviceBackend
import app.showhow.net.Egress
import app.showhow.sanitizer.AuditedResult
import app.showhow.sanitizer.SanitizeResult
import app.showhow.sanitizer.Sanitizer
import app.showhow.voice.OnDeviceStt
import app.showhow.voice.VoiceRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object DebugDiagnostics : DiagnosticsSink {
    private const val ENGINE_TAG = "SHOWHOW_ENGINE"
    private const val SANITIZED_TAG = "SHOWHOW_SANITIZED"

    var dumpTree by mutableStateOf(false)
    var logSanitized by mutableStateOf(false)
    var recordTask by mutableStateOf(false)
        private set
    var recordGoal by mutableStateOf("")

    override val isTreeDumpEnabled: Boolean get() = dumpTree
    override val isSanitizedLogEnabled: Boolean get() = logSanitized
    override val isRecordingEnabled: Boolean get() = recordTask

    fun setRecording(enabled: Boolean) {
        recordTask = enabled
        if (enabled) CaptureLog.start(recordGoal) else CaptureLog.stop()
    }

    override fun onWindowStateChanged(root: AccessibilityNodeInfo?) {
        if (dumpTree) TreeDump.tree(root)
    }

    override fun onViewClicked(event: AccessibilityEvent, interaction: UiInteraction?) {
        if (dumpTree) TreeDump.click(event)
        if (recordTask && interaction != null) CaptureLog.recordClick(interaction)
    }

    override fun onScreenSettled(snapshot: ScreenSnapshot, audited: AuditedResult?) {
        if (recordTask) CaptureLog.recordScreen(snapshot)
        if (logSanitized && audited != null) {
            when (val res = audited.result) {
                is SanitizeResult.Ok -> Log.d(SANITIZED_TAG, Sanitizer.toJson(res.payload))
                is SanitizeResult.Blocked -> Log.d(SANITIZED_TAG, "BLOCKED: ${res.reason} (${snapshot.packageName})")
            }
        }
    }

    override fun onDecision(decision: StepDecision, snapshot: ScreenSnapshot?) {
        val msg = when (decision) {
            is StepDecision.Show -> {
                val el = snapshot?.elementById(decision.targetElementId)
                "Show step=${decision.stepId} isLast=${decision.isLast} class=${el?.className} viewId=${el?.viewId}"
            }
            is StepDecision.NotFound -> "NotFound step=${decision.stepId} canScroll=${decision.canScroll}"
            is StepDecision.Say -> "Say endsSession=${decision.endsSession}"
            StepDecision.OffPath -> "OffPath pkg=${snapshot?.packageName}"
            StepDecision.Blocked -> "Blocked pkg=${snapshot?.packageName}"
            StepDecision.Done -> "Done"
        }
        Log.d(ENGINE_TAG, msg)
    }

    override fun stopRecording() {
        setRecording(false)
    }
}

object DiagnosticsProvider {
    val sink: DiagnosticsSink = DebugDiagnostics
    val hasDebugPanel: Boolean = true
}

@Composable
fun DebugPanel(context: Context) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(
                checked = DebugDiagnostics.dumpTree,
                onCheckedChange = { DebugDiagnostics.dumpTree = it },
            )
            Text(stringResource(R.string.debug_dump_tree))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(
                checked = DebugDiagnostics.logSanitized,
                onCheckedChange = { DebugDiagnostics.logSanitized = it },
            )
            Text(stringResource(R.string.debug_log_sanitized))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(
                checked = DebugDiagnostics.recordTask,
                onCheckedChange = { DebugDiagnostics.setRecording(it) },
            )
            Text(stringResource(R.string.debug_record_task))
        }
        OutlinedTextField(
            value = DebugDiagnostics.recordGoal,
            onValueChange = { DebugDiagnostics.recordGoal = it },
            label = { Text(stringResource(R.string.debug_record_goal)) },
            singleLine = true,
            enabled = !DebugDiagnostics.recordTask,
            modifier = Modifier.fillMaxWidth(),
        )

        var serverUrl by remember { mutableStateOf(Egress.baseUrl) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) { ModelRegistry.refreshProviders() }
        }
        OutlinedTextField(
            value = serverUrl,
            onValueChange = {
                serverUrl = it
                Egress.baseUrl = it
            },
            label = { Text(stringResource(R.string.debug_server_url)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.debug_model_picker), style = MaterialTheme.typography.titleSmall)
            OutlinedButton(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { ModelRegistry.refreshProviders() }
                    }
                },
            ) {
                Text(stringResource(R.string.debug_model_refresh))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = ModelRegistry.selectedId == ModelRegistry.AUTO_ID,
                onClick = { ModelRegistry.select(ModelRegistry.AUTO_ID) },
                label = { Text(stringResource(R.string.debug_model_auto)) },
            )
            ModelRegistry.serverProviders.forEach { p ->
                val id = "server:${p.name}"
                FilterChip(
                    selected = ModelRegistry.selectedId == id,
                    onClick = { ModelRegistry.select(id) },
                    label = { Text("${p.name} (${p.model})") },
                )
            }
            val onDeviceOk = ModelRegistry.onDeviceAvailable()
            FilterChip(
                selected = ModelRegistry.selectedId == OnDeviceBackend.ID,
                onClick = { if (onDeviceOk) ModelRegistry.select(OnDeviceBackend.ID) },
                enabled = onDeviceOk,
                label = {
                    val suffix = if (onDeviceOk) "" else " — ${ModelRegistry.onDeviceUnavailableReason()}"
                    Text("${stringResource(R.string.debug_model_ondevice)}$suffix")
                },
            )
        }

        Text(stringResource(R.string.debug_stt_picker), style = MaterialTheme.typography.titleSmall)
        val onDeviceSttOk = remember { OnDeviceStt.isAvailable(context) }
        val serverStt = ModelRegistry.serverSttProviders
        val serverSttOk = serverStt.isNotEmpty()
        val serverSttLabel = when {
            serverSttOk -> "Server (${serverStt.joinToString { it.name }})"
            ModelRegistry.serverProviders.isNotEmpty() -> "Server (none configured)"
            else -> stringResource(R.string.debug_stt_server)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = VoiceRegistry.selectedSttId == VoiceRegistry.SERVER_SARVAM && serverSttOk,
                onClick = { if (serverSttOk) VoiceRegistry.selectStt(VoiceRegistry.SERVER_SARVAM) },
                enabled = serverSttOk,
                label = { Text(serverSttLabel) },
            )
            FilterChip(
                selected = VoiceRegistry.selectedSttId == VoiceRegistry.ON_DEVICE || (!serverSttOk && onDeviceSttOk),
                onClick = { if (onDeviceSttOk) VoiceRegistry.selectStt(VoiceRegistry.ON_DEVICE) },
                enabled = onDeviceSttOk,
                label = { Text(stringResource(R.string.debug_stt_ondevice)) },
            )
        }
    }
}
