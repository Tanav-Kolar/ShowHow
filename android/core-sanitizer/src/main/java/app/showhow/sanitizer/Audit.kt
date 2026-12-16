package app.showhow.sanitizer

import app.showhow.Rect4

enum class Outcome {
    KEPT,
    MASKED,
    DROPPED,
}

enum class Rule(val id: String) {
    BLOCKED_APP("BLOCKED_APP"),
    BLOCKED_SCREEN("BLOCKED_SCREEN"),
    NOT_ACTIONABLE("NOT_ACTIONABLE"),
    INVISIBLE("INVISIBLE"),
    PASSWORD("PASSWORD"),
    PASSWORD_WRAPPER("PASSWORD_WRAPPER"),
    EMAIL_OR_UPI("EMAIL_OR_UPI"),
    URL("URL"),
    PHONE("PHONE"),
    DIGITS("DIGITS"),
    PERSONAL_ITEM("PERSONAL_ITEM"),
    LONG_TEXT("LONG_TEXT"),
    CAP_TRUNCATED("CAP_TRUNCATED"),
}

/**
 * Per-element audit record produced by [Sanitizer.sanitizeWithAudit].
 *
 * SECURITY: Holds raw screen text ([rawText], [rawDesc]). Must NEVER be `@Serializable`
 * and must NEVER be passed to any type the network layer accepts.
 */
data class AuditEntry(
    val elementId: Int,
    val rawText: String?,
    val rawDesc: String?,
    val role: String,
    val outcome: Outcome,
    val rules: List<Rule>,
    val sentLabel: String?,
    val n: Int?,
    val maskedSpans: List<IntRange> = emptyList(),
    val bounds: Rect4 = Rect4(0, 0, 0, 0),
)

/**
 * Result of [Sanitizer.sanitizeWithAudit].
 *
 * SECURITY: [audit] holds raw screen text and must stay strictly on-device / in-memory.
 */
data class AuditedResult(
    val result: SanitizeResult,
    val audit: List<AuditEntry>,
)
