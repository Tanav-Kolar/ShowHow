package app.showhow

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ActionMode {
    AI_GUIDE,
}

enum class ActionOutcome {
    ACTIVE,
    COMPLETED,
    STOPPED,
    BLOCKED,
    ENDED_EARLY,
}

/**
 * In-memory summary of a guided session for the Activity tab.
 *
 * PRIVACY: Holds only the masked goal/flow title, non-PII step hints, mode, outcome, and timestamps.
 * Never persisted to disk and cleared when [ShowhowService] stops.
 */
data class ActionEntry(
    val id: Long,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val title: String,
    val mode: ActionMode,
    val outcome: ActionOutcome = ActionOutcome.ACTIVE,
    val stepHints: List<String> = emptyList(),
)

object ActionLog {
    const val MAX_ENTRIES = 30
    private const val MAX_HINTS_PER_ENTRY = 12

    private val lock = Any()
    private val buffer = ArrayDeque<ActionEntry>(MAX_ENTRIES)
    private var nextId = 1L
    private var activeId: Long? = null

    /** Observable list (newest first) for Compose UI. */
    var entries by mutableStateOf<List<ActionEntry>>(emptyList())
        private set

    fun start(
        title: String,
        mode: ActionMode,
        atMs: Long = System.currentTimeMillis(),
    ): ActionEntry {
        synchronized(lock) {
            finishActiveLocked(ActionOutcome.STOPPED, atMs)
            val entry = ActionEntry(
                id = nextId++,
                startedAtMs = atMs,
                title = title.trim().ifEmpty { "Guided task" },
                mode = mode,
                outcome = ActionOutcome.ACTIVE,
            )
            activeId = entry.id
            buffer.addFirst(entry)
            while (buffer.size > MAX_ENTRIES) {
                buffer.removeLast()
            }
            publishLocked()
            return entry
        }
    }

    fun recordStep(hintText: String) {
        val clean = hintText.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            val id = activeId ?: return
            val idx = buffer.indexOfFirst { it.id == id }
            if (idx < 0) return
            val cur = buffer[idx]
            if (cur.stepHints.lastOrNull() == clean) return
            val updatedHints = (cur.stepHints + clean).takeLast(MAX_HINTS_PER_ENTRY)
            buffer[idx] = cur.copy(stepHints = updatedHints)
            publishLocked()
        }
    }

    fun markBlocked() {
        synchronized(lock) {
            val id = activeId ?: return
            val idx = buffer.indexOfFirst { it.id == id }
            if (idx < 0) return
            val cur = buffer[idx]
            if (cur.outcome == ActionOutcome.BLOCKED) return
            buffer[idx] = cur.copy(outcome = ActionOutcome.BLOCKED)
            publishLocked()
        }
    }

    fun finish(
        outcome: ActionOutcome,
        atMs: Long = System.currentTimeMillis(),
    ) {
        synchronized(lock) {
            finishActiveLocked(outcome, atMs)
            publishLocked()
        }
    }

    fun clear() {
        synchronized(lock) {
            activeId = null
            buffer.clear()
            publishLocked()
        }
    }

    private fun finishActiveLocked(outcome: ActionOutcome, atMs: Long) {
        val id = activeId ?: return
        val idx = buffer.indexOfFirst { it.id == id }
        if (idx >= 0) {
            val cur = buffer[idx]
            buffer[idx] = cur.copy(
                outcome = if (cur.outcome == ActionOutcome.BLOCKED && outcome == ActionOutcome.STOPPED) {
                    ActionOutcome.BLOCKED
                } else {
                    outcome
                },
                endedAtMs = atMs,
            )
        }
        activeId = null
    }

    private fun publishLocked() {
        entries = buffer.toList()
    }
}
