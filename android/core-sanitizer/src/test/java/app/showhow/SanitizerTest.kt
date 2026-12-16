package app.showhow

import app.showhow.sanitizer.SanitizeResult
import app.showhow.sanitizer.Sanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SanitizerTest {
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
        bounds: Rect4 = Rect4(0, id * 100, 400, id * 100 + 80),
    ) = UiElement(id, parentId, className, null, text, desc, clickable, scrollable, password, visible, bounds)

    @Test
    fun blockedPackagesReturnBlockedWithNoPayload() {
        val snap = ScreenSnapshot(
            "com.google.android.apps.nbu.paisa.user",
            listOf(el(0, text = "Pay ₹500")),
            0L,
        )
        val res = Sanitizer.sanitize(snap)
        assertTrue(res is SanitizeResult.Blocked)
    }

    @Test
    fun keepsActionableExtractsDescendantLabelAndMapsRolesInReadingOrder() {
        val snap = ScreenSnapshot(
            "com.android.settings",
            listOf(
                // Lower on screen (should be n=2 after sorting)
                el(0, className = "android.widget.LinearLayout", text = null, clickable = true, bounds = Rect4(0, 300, 400, 380)),
                el(1, parentId = 0, className = "android.widget.TextView", text = "Display", clickable = false, bounds = Rect4(20, 310, 300, 370)),
                // Higher on screen (should be n=1 after sorting)
                el(2, className = "android.widget.Switch", text = "Dark theme", clickable = true, bounds = Rect4(0, 100, 400, 180)),
                // Invisible (dropped)
                el(3, className = "android.widget.Button", text = "Hidden", clickable = true, visible = false),
            ),
            0L,
        )
        val ok = Sanitizer.sanitize(snap) as SanitizeResult.Ok
        assertEquals(2, ok.payload.elements.size)
        assertEquals(1, ok.payload.elements[0].n)
        assertEquals("switch", ok.payload.elements[0].role)
        assertEquals("Dark theme", ok.payload.elements[0].label)
        assertEquals(2, ok.localMap[1])

        assertEquals(2, ok.payload.elements[1].n)
        assertEquals("other", ok.payload.elements[1].role)
        assertEquals("Display", ok.payload.elements[1].label)
        assertEquals(0, ok.localMap[2])
    }

    @Test
    fun dropsPasswordNodesAndClickablePasswordWrappers() {
        val snap = ScreenSnapshot(
            "com.example.login",
            listOf(
                el(0, className = "android.widget.EditText", text = null, clickable = true, password = true),
                el(1, className = "android.widget.FrameLayout", text = "PIN box", clickable = true, password = false),
                el(2, parentId = 1, className = "android.widget.EditText", text = null, clickable = false, password = true),
                el(3, className = "android.widget.Button", text = "Sign in", clickable = true),
            ),
            0L,
        )
        val ok = Sanitizer.sanitize(snap) as SanitizeResult.Ok
        assertEquals(1, ok.payload.elements.size)
        assertEquals("Sign in", ok.payload.elements[0].label)
        assertEquals("button", ok.payload.elements[0].role)
    }

    @Test
    fun personalContentAppMasksScrollableItemsButKeepsFixedControls() {
        val snap = ScreenSnapshot(
            "com.whatsapp",
            listOf(
                el(0, className = "android.widget.ImageButton", desc = "Search", clickable = true, bounds = Rect4(0, 20, 100, 80)),
                el(1, className = "androidx.recyclerview.widget.RecyclerView", clickable = false, scrollable = true, bounds = Rect4(0, 100, 400, 800)),
                el(2, parentId = 1, className = "android.widget.LinearLayout", text = "Ramesh Kumar", clickable = true, bounds = Rect4(0, 120, 400, 220)),
                el(3, parentId = 1, className = "android.widget.LinearLayout", text = "Sunita Devi", clickable = true, bounds = Rect4(0, 240, 400, 340)),
                el(4, className = "android.widget.FloatingActionButton", desc = "New chat", clickable = true, bounds = Rect4(300, 850, 380, 930)),
            ),
            0L,
        )
        val ok = Sanitizer.sanitize(snap) as SanitizeResult.Ok
        assertEquals(listOf("Search", "<ITEM_1>", "<ITEM_2>", "New chat"), ok.payload.elements.map { it.label })
        assertEquals(listOf("button", "list_item", "list_item", "button"), ok.payload.elements.map { it.role })
    }

    @Test
    fun leakTestNoPiiTokensAppearInSerializedPayload() {
        val piiTokens = listOf(
            "priya.sharma@example.com",
            "priya@okhdfcbank",
            "9876543210",
            "+91 98123 45678",
            "https://secret.example.com/reset",
            "This is a very long private message that should never leave the phone under any circumstances",
            "Ramesh Kumar",
            "Sunita Devi",
        )

        val snap = ScreenSnapshot(
            packageName = "com.whatsapp",
            elements = listOf(
                el(0, className = "android.widget.Button", text = "Email priya.sharma@example.com", bounds = Rect4(0, 10, 400, 60)),
                el(1, className = "android.widget.Button", text = "Pay priya@okhdfcbank", bounds = Rect4(0, 70, 400, 120)),
                el(2, className = "android.widget.Button", text = "Call 9876543210", bounds = Rect4(0, 130, 400, 180)),
                el(3, className = "android.widget.Button", text = "WA +91 98123 45678", bounds = Rect4(0, 190, 400, 240)),
                el(4, className = "android.widget.Button", text = "Open https://secret.example.com/reset", bounds = Rect4(0, 250, 400, 300)),
                el(5, className = "android.widget.Button", text = piiTokens[5], bounds = Rect4(0, 310, 400, 360)),
                el(6, className = "android.widget.EditText", text = null, password = true, bounds = Rect4(0, 370, 400, 420)),
                el(7, className = "androidx.recyclerview.widget.RecyclerView", clickable = false, scrollable = true, bounds = Rect4(0, 430, 400, 800)),
                el(8, parentId = 7, className = "android.widget.LinearLayout", text = "Ramesh Kumar", bounds = Rect4(0, 450, 400, 520)),
                el(9, parentId = 7, className = "android.widget.LinearLayout", text = "Sunita Devi", bounds = Rect4(0, 530, 400, 600)),
            ),
            takenAtMs = 1_000L,
        )

        val ok = Sanitizer.sanitize(snap) as SanitizeResult.Ok
        val serialized = Sanitizer.toJson(ok.payload)

        for (token in piiTokens) {
            assertFalse("PII token leaked into sanitized JSON: $token\n$serialized", serialized.contains(token))
        }
        assertTrue(serialized.contains("<EMAIL>"))
        assertTrue(serialized.contains("<NUMBER>"))
        assertTrue(serialized.contains("<URL>"))
        assertTrue(serialized.contains("<TEXT_6>"))
        assertTrue(serialized.contains("<ITEM_1>"))
        assertTrue(serialized.contains("<ITEM_2>"))
        // Ensure raw class names never leak into roles
        assertFalse(serialized.contains("android.widget."))
    }

    @Test
    fun keepsNonClickableSeekBarAsSlider() {
        val snap = ScreenSnapshot(
            packageName = "com.android.systemui",
            elements = listOf(
                el(
                    id = 0,
                    className = "android.widget.SeekBar",
                    desc = "Display brightness",
                    clickable = false,
                    bounds = Rect4(40, 120, 1000, 220),
                ),
            ),
            takenAtMs = 1_000L,
        )
        val ok = Sanitizer.sanitize(snap) as SanitizeResult.Ok
        assertEquals(1, ok.payload.elements.size)
        assertEquals("slider", ok.payload.elements[0].role)
        assertEquals("Display brightness", ok.payload.elements[0].label)
    }
}
