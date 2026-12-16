package app.showhow.diagnostics

import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.showhow.ScreenSnapshot
import app.showhow.StepDecision
import app.showhow.UiInteraction
import app.showhow.sanitizer.AuditedResult

/**
 * Diagnostics hook implemented differently in `src/debug` vs `src/release`
 * so release APKs contain zero tree-dump, capture, or debug UI code.
 */
interface DiagnosticsSink {
    val isTreeDumpEnabled: Boolean get() = false
    val isSanitizedLogEnabled: Boolean get() = false
    val isRecordingEnabled: Boolean get() = false

    fun onWindowStateChanged(root: AccessibilityNodeInfo?) {}
    fun onViewClicked(event: AccessibilityEvent, interaction: UiInteraction?) {}
    fun onScreenSettled(snapshot: ScreenSnapshot, audited: AuditedResult?) {}
    fun onDecision(decision: StepDecision, snapshot: ScreenSnapshot?) {}
    fun stopRecording() {}
}
