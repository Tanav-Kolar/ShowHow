package app.showhow.sanitizer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.showhow.net.Destination
import app.showhow.net.EgressRecord

/**
 * In-memory log entry for "What Showhow sends".
 *
 * SECURITY: Holds [audit] with raw screen text. Never persisted to disk and never serialized.
 */
data class LogEntry(
    val id: Long,
    val atMs: Long,
    val packageName: String,
    val blocked: Boolean,
    val reason: String?,
    val payloadJson: String?,
    val audit: List<AuditEntry>,
    val destination: Destination = Destination.NONE,
    val kind: String = "screen_check",
    val responseSummary: String? = null,
    val error: String? = null,
)

/**
 * In-memory ring buffer of the last [MAX_ENTRIES] sanitize runs.
 * Cleared when [app.showhow.ShowhowService] stops; nothing is written to disk.
 */
object SendLog {
    const val MAX_ENTRIES = 20

    private val lock = Any()
    private val buffer = ArrayDeque<LogEntry>(MAX_ENTRIES)
    private var nextId = 1L
    private var lastSessionKey: String? = null

    /** Observable list (newest first) for Compose UI. */
    var entries by mutableStateOf<List<LogEntry>>(emptyList())
        private set

    fun record(
        packageName: String,
        audited: AuditedResult,
        atMs: Long = System.currentTimeMillis(),
        deduplicateSession: Boolean = false,
        destination: Destination = Destination.NONE,
    ): LogEntry? {
        val blocked: Boolean
        val reason: String?
        val payloadJson: String?
        when (val r = audited.result) {
            is SanitizeResult.Ok -> {
                blocked = false
                reason = null
                payloadJson = Sanitizer.toJson(r.payload)
            }
            is SanitizeResult.Blocked -> {
                blocked = true
                reason = r.reason
                payloadJson = null
            }
        }
        val key = if (blocked) "BLOCKED:$packageName:$reason" else "OK:$payloadJson"

        synchronized(lock) {
            if (deduplicateSession && key == lastSessionKey) {
                return null
            }
            if (deduplicateSession) {
                lastSessionKey = key
            }
            val entry = LogEntry(
                id = nextId++,
                atMs = atMs,
                packageName = packageName,
                blocked = blocked,
                reason = reason,
                payloadJson = payloadJson,
                audit = audited.audit,
                destination = destination,
            )
            if (buffer.size >= MAX_ENTRIES) {
                buffer.removeLast()
            }
            buffer.addFirst(entry)
            entries = buffer.toList()
            return entry
        }
    }

    /** Records an actual model egress call (SERVER or ON_DEVICE) with its payload and response summary. */
    fun recordEgress(record: EgressRecord): LogEntry = recordEgress(
        kind = record.kind,
        packageName = record.packageName,
        destination = record.destination,
        payloadJson = record.payloadJson,
        responseSummary = record.responseSummary,
        error = record.error,
    )

    fun recordEgress(
        kind: String,
        packageName: String,
        destination: Destination,
        payloadJson: String,
        responseSummary: String?,
        error: String?,
        atMs: Long = System.currentTimeMillis(),
    ): LogEntry {
        synchronized(lock) {
            val entry = LogEntry(
                id = nextId++,
                atMs = atMs,
                packageName = packageName,
                blocked = false,
                reason = null,
                payloadJson = payloadJson,
                audit = emptyList(),
                destination = destination,
                kind = kind,
                responseSummary = responseSummary,
                error = error,
            )
            if (buffer.size >= MAX_ENTRIES) {
                buffer.removeLast()
            }
            buffer.addFirst(entry)
            entries = buffer.toList()
            return entry
        }
    }

    fun resetSessionDedupe() {
        synchronized(lock) {
            lastSessionKey = null
        }
    }

    fun findById(id: Long): LogEntry? = synchronized(lock) {
        buffer.firstOrNull { it.id == id }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            lastSessionKey = null
            entries = emptyList()
        }
    }
}
