package app.showhow

import app.showhow.sanitizer.AppLists
import app.showhow.sanitizer.AuditEntry
import app.showhow.sanitizer.Outcome
import app.showhow.sanitizer.Rule
import app.showhow.sanitizer.SanitizeResult
import app.showhow.sanitizer.Sanitizer
import app.showhow.sanitizer.ScreenBlock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Test
import java.io.File

/**
 * JVM report runner invoked exclusively by `./gradlew :app:sanitizerReport`.
 * Excluded from normal `testDebugUnitTest` runs in `app/build.gradle.kts`.
 */
class SanitizerReportRunner {
    @Serializable
    private data class ExpectSpec(
        val forbiddenTokens: List<String> = emptyList(),
        val knownGap: Boolean = false,
        val expectedRules: List<String> = emptyList(),
        val blocked: Boolean? = null,
        val screenBlock: SyntheticScreenBlock? = null,
    )

    @Serializable
    private data class SyntheticScreenBlock(
        val packageName: String,
        val anchor: ElementMatcher,
        val reason: String,
    )

    private data class CanaryHit(
        val fileRel: String,
        val elementN: Int?,
        val ruleHistory: String,
        val canary: String,
        val matchedToken: String,
    )

    private data class ScreenReportData(
        val relPath: String,
        val screen: ScreenSnapshot,
        val audit: List<AuditEntry>,
        val blockedReason: String?,
        val payloadJson: String,
        val statusLabel: String,
        val expectFailure: String?,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    @Test
    fun generateReportAndCheckCanaries() {
        val fixturesDir = File(System.getProperty("showhow.fixturesDir") ?: "../../evals/fixtures").canonicalFile
        val reportsDir = File(System.getProperty("showhow.reportsDir") ?: "../../evals/reports").canonicalFile
        reportsDir.mkdirs()

        val screenFiles = listOf("private", "public")
            .map { File(fixturesDir, it) }
            .filter { it.exists() }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.name.endsWith(".screen.json") }.toList() }
            .sortedBy { it.absolutePath }

        val screenReports = ArrayList<ScreenReportData>(screenFiles.size)
        val ruleCounts = linkedMapOf<Rule, Int>().apply {
            Rule.entries.forEach { put(it, 0) }
        }
        val expectFailures = ArrayList<String>()
        val knownGaps = ArrayList<String>()

        var totalSeen = 0
        var totalSent = 0
        var totalMasked = 0
        var totalDropped = 0
        var totalBlockedScreens = 0

        for (screenFile in screenFiles) {
            val relPath = screenFile.relativeTo(fixturesDir).path.replace(File.separatorChar, '/')
            val screen = json.decodeFromString(ScreenSnapshot.serializer(), screenFile.readText(Charsets.UTF_8))

            val stem = screenFile.name.removeSuffix(".screen.json")
            val expectFile = File(screenFile.parentFile, "$stem.expect.json")
            val expect = if (expectFile.exists()) {
                json.decodeFromString(ExpectSpec.serializer(), expectFile.readText(Charsets.UTF_8))
            } else {
                null
            }

            val blockedScreens = if (expect?.screenBlock != null) {
                AppLists.BLOCKED_SCREENS + ScreenBlock(
                    packageName = expect.screenBlock.packageName,
                    anchor = expect.screenBlock.anchor,
                    reason = expect.screenBlock.reason,
                )
            } else {
                AppLists.BLOCKED_SCREENS
            }

            val audited = Sanitizer.sanitizeWithAudit(screen, blockedScreens = blockedScreens)
            val blockedReason: String?
            val payloadJson: String
            when (val res = audited.result) {
                is SanitizeResult.Ok -> {
                    blockedReason = null
                    payloadJson = Sanitizer.toPrettyJson(res.payload)
                }
                is SanitizeResult.Blocked -> {
                    blockedReason = res.reason
                    payloadJson = """{"blocked": true, "reason": "${escapeJson(res.reason)}"}"""
                    totalBlockedScreens++
                }
            }

            // Write *.sanitized.json and *.audit.json next to *.screen.json
            File(screenFile.parentFile, "$stem.sanitized.json").writeText(payloadJson + "\n", Charsets.UTF_8)
            File(screenFile.parentFile, "$stem.audit.json").writeText(
                formatAuditJson(relPath, blockedReason, audited.audit) + "\n",
                Charsets.UTF_8,
            )

            totalSeen += audited.audit.size
            for (entry in audited.audit) {
                when (entry.outcome) {
                    Outcome.KEPT -> totalSent++
                    Outcome.MASKED -> {
                        totalSent++
                        totalMasked++
                    }
                    Outcome.DROPPED -> totalDropped++
                }
                for (r in entry.rules) {
                    ruleCounts[r] = (ruleCounts[r] ?: 0) + 1
                }
            }

            var statusLabel = "PASS"
            var expectFailure: String? = null
            if (expect != null) {
                val leakedTokens = expect.forbiddenTokens.filter { token ->
                    payloadJson.contains(token, ignoreCase = true)
                }
                val missingRules = expect.expectedRules.filter { ruleId ->
                    audited.audit.none { entry -> entry.rules.any { it.id == ruleId } }
                }
                val blockedMismatch = expect.blocked != null && expect.blocked != (blockedReason != null)

                if (leakedTokens.isNotEmpty()) {
                    if (expect.knownGap) {
                        statusLabel = "KNOWN GAP"
                        knownGaps.add("$relPath: leaked expected gap token(s): ${leakedTokens.joinToString()}")
                    } else {
                        statusLabel = "FAIL"
                        expectFailure = "Leaked forbidden token(s): ${leakedTokens.joinToString()}"
                    }
                } else if (missingRules.isNotEmpty()) {
                    statusLabel = "FAIL"
                    expectFailure = "Missing expected rule(s): ${missingRules.joinToString()}"
                } else if (blockedMismatch) {
                    statusLabel = "FAIL"
                    expectFailure = "Expected blocked=${expect.blocked}, got ${blockedReason != null}"
                }

                if (expectFailure != null) {
                    expectFailures.add("$relPath: $expectFailure")
                }
            }

            screenReports.add(
                ScreenReportData(
                    relPath = relPath,
                    screen = screen,
                    audit = audited.audit,
                    blockedReason = blockedReason,
                    payloadJson = payloadJson,
                    statusLabel = statusLabel,
                    expectFailure = expectFailure,
                ),
            )
        }

        // Canary leak scan against evals/fixtures/private/canaries.txt
        val canariesFile = File(fixturesDir, "private/canaries.txt")
        val canaries = if (canariesFile.exists()) {
            canariesFile.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
        } else {
            emptyList()
        }

        val canaryHits = ArrayList<CanaryHit>()
        if (canaries.isNotEmpty()) {
            for (sr in screenReports) {
                if (sr.blockedReason != null) continue
                val parsedPayload = runCatching {
                    Json.decodeFromString(app.showhow.sanitizer.SanitizedScreen.serializer(), sr.payloadJson)
                }.getOrNull() ?: continue

                for (canary in canaries) {
                    val normCanaryDigits = normalizeDigits(canary)
                    val tokens = canary.split(Regex("""[\s,;/|]+""")).filter { it.length >= 4 }

                    for (el in parsedPayload.elements) {
                        val auditEntry = sr.audit.firstOrNull { it.n == el.n }
                        val ruleHist = auditEntry?.rules?.joinToString(",") { it.id }.orEmpty().ifEmpty { "NONE" }

                        var hitToken: String? = null
                        if (el.label.contains(canary, ignoreCase = true)) {
                            hitToken = canary
                        } else if (normCanaryDigits.length >= 6 && normalizeDigits(el.label).contains(normCanaryDigits)) {
                            hitToken = normCanaryDigits
                        } else {
                            val tok = tokens.firstOrNull { t -> el.label.contains(t, ignoreCase = true) }
                            if (tok != null) hitToken = tok
                        }

                        if (hitToken != null) {
                            canaryHits.add(
                                CanaryHit(
                                    fileRel = sr.relPath,
                                    elementN = el.n,
                                    ruleHistory = ruleHist,
                                    canary = canary,
                                    matchedToken = hitToken,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // Write public summary (counts only — no raw text, no canary values)
        val summaryMd = buildString {
            appendLine("# Sanitizer Report Summary")
            appendLine()
            appendLine("- Screens processed: ${screenReports.size}")
            appendLine("- Blocked screens: $totalBlockedScreens")
            appendLine("- Elements seen: $totalSeen")
            appendLine("- Elements sent: $totalSent")
            appendLine("- Elements masked: $totalMasked")
            appendLine("- Elements dropped: $totalDropped")
            appendLine("- Known gaps: ${knownGaps.size}")
            appendLine("- Expectation failures: ${expectFailures.size}")
            appendLine("- Canary file present: ${canariesFile.exists()} (${canaries.size} entries)")
            appendLine("- Canary hits: ${canaryHits.size}")
            appendLine()
            appendLine("## Rule Counts")
            appendLine()
            for ((rule, count) in ruleCounts) {
                appendLine("- `${rule.id}`: $count")
            }
        }
        File(reportsDir, "sanitizer-summary.md").writeText(summaryMd, Charsets.UTF_8)

        // Write self-contained private HTML report (gitignored)
        val html = buildHtmlReport(
            screenReports = screenReports,
            totalBlockedScreens = totalBlockedScreens,
            totalSeen = totalSeen,
            totalSent = totalSent,
            totalMasked = totalMasked,
            totalDropped = totalDropped,
            ruleCounts = ruleCounts,
            knownGaps = knownGaps,
            expectFailures = expectFailures,
            canaryCount = canaries.size,
            canaryHits = canaryHits,
        )
        File(reportsDir, "sanitizer-report.private.html").writeText(html, Charsets.UTF_8)

        // Print summary + canary section to stdout
        println("=== SANITIZER REPORT SUMMARY ===")
        println("Screens: ${screenReports.size} | Blocked: $totalBlockedScreens | Seen: $totalSeen | Sent: $totalSent | Masked: $totalMasked | Dropped: $totalDropped")
        println("Rules: " + ruleCounts.entries.joinToString(", ") { "${it.key.id}=${it.value}" })
        if (knownGaps.isNotEmpty()) {
            println("Known gaps (${knownGaps.size}):")
            knownGaps.forEach { println("  - $it") }
        }
        println("=== CANARY SCAN (${canaries.size} canaries) ===")
        if (canaryHits.isEmpty()) {
            println("Canary hits: 0")
        } else {
            println("Canary hits: ${canaryHits.size}")
            canaryHits.forEach { hit ->
                println("  HIT file=${hit.fileRel} n=${hit.elementN} rules=[${hit.ruleHistory}] matched='${hit.matchedToken}'")
            }
        }

        if (canaryHits.isNotEmpty() || expectFailures.isNotEmpty()) {
            val msg = buildString {
                if (canaryHits.isNotEmpty()) {
                    appendLine("Canary leak detected (${canaryHits.size} hit(s)):")
                    canaryHits.forEach { appendLine("  - ${it.fileRel} n=${it.elementN} rules=[${it.ruleHistory}] matched=${it.matchedToken}") }
                }
                if (expectFailures.isNotEmpty()) {
                    appendLine("Synthetic expectation failure(s) (${expectFailures.size}):")
                    expectFailures.forEach { appendLine("  - $it") }
                }
            }
            throw AssertionError(msg)
        }
    }

    private fun normalizeDigits(input: String): String {
        val digitsOnly = input.filter { it.isDigit() }
        return if (digitsOnly.length > 10 && digitsOnly.startsWith("91")) {
            digitsOnly.removePrefix("91")
        } else {
            digitsOnly
        }
    }

    private fun formatAuditJson(relPath: String, blockedReason: String?, audit: List<AuditEntry>): String {
        val sb = StringBuilder()
        sb.appendLine("{")
        sb.appendLine("""  "screen": "${escapeJson(relPath)}",""")
        sb.appendLine("""  "blockedReason": ${blockedReason?.let { "\"${escapeJson(it)}\"" } ?: "null"},""")
        sb.appendLine("""  "entries": [""")
        audit.forEachIndexed { idx, e ->
            val comma = if (idx < audit.lastIndex) "," else ""
            val rulesJson = e.rules.joinToString(", ") { "\"${it.id}\"" }
            sb.appendLine("    {")
            sb.appendLine("""      "elementId": ${e.elementId},""")
            sb.appendLine("""      "rawText": ${e.rawText?.let { "\"${escapeJson(it)}\"" } ?: "null"},""")
            sb.appendLine("""      "rawDesc": ${e.rawDesc?.let { "\"${escapeJson(it)}\"" } ?: "null"},""")
            sb.appendLine("""      "role": "${escapeJson(e.role)}",""")
            sb.appendLine("""      "outcome": "${e.outcome.name}",""")
            sb.appendLine("""      "rules": [$rulesJson],""")
            sb.appendLine("""      "sentLabel": ${e.sentLabel?.let { "\"${escapeJson(it)}\"" } ?: "null"},""")
            sb.appendLine("""      "n": ${e.n ?: "null"}""")
            sb.appendLine("    }$comma")
        }
        sb.appendLine("  ]")
        sb.append("}")
        return sb.toString()
    }

    private fun buildHtmlReport(
        screenReports: List<ScreenReportData>,
        totalBlockedScreens: Int,
        totalSeen: Int,
        totalSent: Int,
        totalMasked: Int,
        totalDropped: Int,
        ruleCounts: Map<Rule, Int>,
        knownGaps: List<String>,
        expectFailures: List<String>,
        canaryCount: Int,
        canaryHits: List<CanaryHit>,
    ): String = buildString {
        appendLine("<!DOCTYPE html><html lang='en'><head><meta charset='utf-8'>")
        appendLine("<title>Showhow Sanitizer Report (Private)</title>")
        appendLine("<style>")
        appendLine("body{font-family:system-ui,-apple-system,sans-serif;margin:24px;background:#f7f7f9;color:#111;}")
        appendLine(".card{background:#fff;border:1px solid #ddd;border-radius:10px;padding:16px;margin-bottom:20px;}")
        appendLine(".grid{display:grid;grid-template-columns:1fr 1fr;gap:16px;}")
        appendLine(".row{padding:6px 0;border-bottom:1px solid #eee;font-size:13px;}")
        appendLine(".dropped{text-decoration:line-through;color:#888;}")
        appendLine(".hl{background:#ffe082;font-weight:700;padding:0 2px;border-radius:3px;}")
        appendLine(".chip{display:inline-block;background:#eceff1;border-radius:4px;padding:1px 6px;font-family:monospace;font-size:11px;margin-right:4px;}")
        appendLine(".badge{display:inline-block;padding:2px 8px;border-radius:6px;font-size:12px;font-weight:700;}")
        appendLine(".PASS{background:#e8f5e9;color:#1b5e20;}.KNOWN{background:#fff8e1;color:#8d6e00;}.FAIL{background:#ffebee;color:#b71c1c;}")
        appendLine("pre{background:#f1f3f5;padding:12px;border-radius:8px;overflow:auto;font-size:12px;margin:0;}")
        appendLine("</style></head><body>")
        appendLine("<h1>Showhow Sanitizer Report (Private — Never Commit)</h1>")
        appendLine("<div class='card'><h2>Summary</h2>")
        appendLine("<p><b>Screens:</b> ${screenReports.size} | <b>Blocked:</b> $totalBlockedScreens | <b>Seen:</b> $totalSeen | <b>Sent:</b> $totalSent | <b>Masked:</b> $totalMasked | <b>Dropped:</b> $totalDropped</p>")
        appendLine("<p><b>Rules:</b> " + ruleCounts.entries.joinToString(" ") { "<span class='chip'>${it.key.id}: ${it.value}</span>" } + "</p>")
        appendLine("<p><b>Canaries checked:</b> $canaryCount | <b>Canary hits:</b> ${canaryHits.size} | <b>Known gaps:</b> ${knownGaps.size} | <b>Failures:</b> ${expectFailures.size}</p>")
        if (canaryHits.isNotEmpty()) {
            appendLine("<h3>Canary Hits</h3><ul>")
            canaryHits.forEach { hit ->
                appendLine("<li><code>${escapeHtml(hit.fileRel)}</code> n=${hit.elementN} [${escapeHtml(hit.ruleHistory)}] matched <b>${escapeHtml(hit.matchedToken)}</b></li>")
            }
            appendLine("</ul>")
        }
        appendLine("</div>")

        for (sr in screenReports) {
            val badgeClass = when (sr.statusLabel) {
                "PASS" -> "PASS"
                "KNOWN GAP" -> "KNOWN"
                else -> "FAIL"
            }
            appendLine("<div class='card'>")
            appendLine("<h3>${escapeHtml(sr.relPath)} <span class='badge $badgeClass'>${escapeHtml(sr.statusLabel)}</span></h3>")
            if (sr.expectFailure != null) {
                appendLine("<p style='color:#b71c1c'><b>Failure:</b> ${escapeHtml(sr.expectFailure)}</p>")
            }
            appendLine("<div class='grid'><div><h4>Raw Elements</h4>")
            for (e in sr.audit) {
                val raw = e.rawText?.takeIf { it.isNotBlank() } ?: e.rawDesc?.takeIf { it.isNotBlank() } ?: "(empty)"
                val rawHtml = highlightSpansHtml(raw, e.maskedSpans)
                val rowClass = if (e.outcome == Outcome.DROPPED) "row dropped" else "row"
                val chips = e.rules.joinToString("") { "<span class='chip'>${it.id}</span>" }
                appendLine("<div class='$rowClass'><div>#${e.elementId} (${escapeHtml(e.role)}) $rawHtml → <code>${escapeHtml(e.sentLabel ?: "dropped")}</code></div><div>$chips</div></div>")
            }
            appendLine("</div><div><h4>Payload JSON</h4><pre>${escapeHtml(sr.payloadJson)}</pre></div></div></div>")
        }
        appendLine("</body></html>")
    }

    private fun highlightSpansHtml(raw: String, spans: List<IntRange>): String {
        if (spans.isEmpty()) return escapeHtml(raw)
        val sb = StringBuilder()
        var cursor = 0
        for (span in spans) {
            val start = span.first.coerceIn(0, raw.length)
            val end = (span.last + 1).coerceIn(start, raw.length)
            if (start > cursor) sb.append(escapeHtml(raw.substring(cursor, start)))
            if (end > start) sb.append("<span class='hl'>").append(escapeHtml(raw.substring(start, end))).append("</span>")
            cursor = end
        }
        if (cursor < raw.length) sb.append(escapeHtml(raw.substring(cursor)))
        return sb.toString()
    }

    private fun escapeHtml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun escapeJson(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }
}
