package app.showhow.diagnostics

import android.content.Context
import androidx.compose.runtime.Composable

object DiagnosticsProvider {
    val sink: DiagnosticsSink = object : DiagnosticsSink {}
    val hasDebugPanel: Boolean = false
}

@Composable
fun DebugPanel(context: Context) = Unit
