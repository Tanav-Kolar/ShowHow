package app.showhow

import app.showhow.sanitizer.Outcome
import app.showhow.sanitizer.Rule
import app.showhow.sanitizer.SanitizeResult
import app.showhow.sanitizer.Sanitizer
import app.showhow.sanitizer.ScreenBlock
import app.showhow.sanitizer.SendLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.zip.GZIPInputStream

class SanitizerAuditTest {
    private fun el(
        id: Int,
        parentId: Int? = null,
        className: String = "android.widget.Button",
        text: String? = null,
        desc: String? = null,
        clickable: Boolean = true,
        scrollable: Boolean = false,
        password: Boolean = false,
        visible: Boolean = true,
        top: Int = id * 100,
    ) = UiElement(
        id = id,
        parentId = parentId,
        className = className,
        viewId = null,
        text = text,
        desc = desc,
        clickable = clickable,
        scrollable = scrollable,
        password = password,
        visible = visible,
        bounds = Rect4(0, top, 400, top + 80),
    )

    @Test
    fun auditCountsAddUpForEveryElement() {
        val screen = ScreenSnapshot(
            packageName = "com.whatsapp",
            elements = listOf(
                el(1, className = "androidx.recyclerview.widget.RecyclerView", clickable = false, scrollable = true),
                el(2, parentId = 1, text = "Ramesh: hi"),
                el(3, text = "Settings", top = 500),
                el(4, text = "Hidden", visible = false),
                el(5, text = "Static", clickable = false),
                el(6, text = "secret", password = true),
                el(7, text = "Wrapper"),
                el(8, parentId = 7, text = "pin", password = true),
            ),
            takenAtMs = 1L,
        )

        val audited = Sanitizer.sanitizeWithAudit(screen)
        assertEquals(Sanitizer.sanitize(screen), audited.result)

        val seen = audited.audit.size
        val kept = audited.audit.count { it.outcome == Outcome.KEPT }
        val masked = audited.audit.count { it.outcome == Outcome.MASKED }
        val dropped = audited.audit.count { it.outcome == Outcome.DROPPED }

        assertEquals(screen.elements.size, seen)
        assertEquals(seen, kept + masked + dropped)
        assertEquals(1, kept)
        assertEquals(1, masked)
        assertEquals(6, dropped)
    }

    @Test
    fun everyRuleIdAppearsForItsCase() {
        val seenRules = mutableSetOf<Rule>()

        // BLOCKED_APP
        val blockedApp = ScreenSnapshot("com.phonepe.app", listOf(el(1, text = "Pay")), 1L)
        seenRules += Sanitizer.sanitizeWithAudit(blockedApp).audit.flatMap { it.rules }

        // BLOCKED_SCREEN
        val block = ScreenBlock("com.digilocker.android", ElementMatcher(textAny = listOf("Document Viewer")), "doc")
        val blockedScr = ScreenSnapshot(
            "com.digilocker.android",
            listOf(el(1, text = "Document Viewer", clickable = false), el(2, text = "Aadhaar")),
            1L,
        )
        seenRules += Sanitizer.sanitizeWithAudit(blockedScr, blockedScreens = listOf(block)).audit.flatMap { it.rules }

        // Remaining rules
        val mixed = ScreenSnapshot(
            packageName = "com.whatsapp",
            elements = listOf(
                el(1, className = "androidx.recyclerview.widget.RecyclerView", clickable = false, scrollable = true),
                el(2, parentId = 1, text = "Alice"),
                el(3, text = "Hidden", visible = false),
                el(4, text = "pwd", password = true),
                el(5, text = "wrap"),
                el(6, parentId = 5, text = "pin", password = true),
                el(7, text = "Pay a@okaxis", top = 700),
                el(8, text = "Visit https://example.com", top = 800),
                el(9, text = "Call +91 9876543210", top = 900),
                el(10, text = "Code 1234 5678", top = 1000),
                el(11, text = "A very long label that definitely goes beyond forty characters here", top = 1100),
            ),
            takenAtMs = 1L,
            truncated = true,
        )
        seenRules += Sanitizer.sanitizeWithAudit(mixed).audit.flatMap { it.rules }

        assertEquals(Rule.entries.toSet(), seenRules)
    }

    @Test
    fun blockedScreenReturnsBlockedFromSanitizerAndEngine() {
        val block = ScreenBlock(
            packageName = "com.example.docs",
            anchor = ElementMatcher(textAny = listOf("Sensitive Document")),
            reason = "doc_viewer",
        )
        val screen = ScreenSnapshot(
            packageName = "com.example.docs",
            elements = listOf(
                el(1, text = "Sensitive Document", clickable = false),
                el(2, text = "Download"),
            ),
            takenAtMs = 1L,
        )

        val res = Sanitizer.sanitizeWithAudit(screen, blockedScreens = listOf(block)).result
        assertEquals(SanitizeResult.Blocked("blocked_screen:doc_viewer"), res)
        assertEquals(
            "blocked_screen:doc_viewer",
            app.showhow.sanitizer.AppLists.blockReason(screen, blockedScreens = listOf(block)),
        )
    }

    @Test
    fun sendLogDeduplicatesSessionAndCapsAt20() {
        SendLog.clear()
        val s1 = ScreenSnapshot("com.android.settings", listOf(el(1, text = "Display")), 1L)
        val a1 = Sanitizer.sanitizeWithAudit(s1)

        assertNotNull(SendLog.record("com.android.settings", a1, deduplicateSession = true))
        assertNull(SendLog.record("com.android.settings", a1, deduplicateSession = true))

        for (i in 1..25) {
            val sx = ScreenSnapshot("com.android.settings", listOf(el(1, text = "Item $i")), i.toLong())
            SendLog.record("com.android.settings", Sanitizer.sanitizeWithAudit(sx), deduplicateSession = false)
        }
        assertEquals(SendLog.MAX_ENTRIES, SendLog.entries.size)
        SendLog.clear()
        assertEquals(0, SendLog.entries.size)
    }

    @Test
    fun captureLogChunksAndDecodes() {
        val bigJson = """{"type":"screen","data":"${"x".repeat(6000)}"}"""
        val lines = CaptureLog.encodeRecordChunks("traj1", 7, bigJson, maxChunkChars = 16)
        assertTrue(lines.size > 1)
        val b64 = lines.mapIndexed { idx, line ->
            val parts = line.split(" ", limit = 5)
            assertEquals("CAP", parts[0])
            assertEquals("traj1", parts[1])
            assertEquals("7", parts[2])
            assertEquals("${idx + 1}/${lines.size}", parts[3])
            assertTrue(parts[4].length <= 16)
            parts[4]
        }.joinToString("")

        val decoded = GZIPInputStream(ByteArrayInputStream(Base64.getDecoder().decode(b64)))
            .bufferedReader(Charsets.UTF_8)
            .readText()
        assertEquals(bigJson, decoded)
    }
}
