package app.showhow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MatcherTest {
    private fun el(
        id: Int,
        parentId: Int? = null,
        className: String = "android.widget.TextView",
        viewId: String? = null,
        text: String? = null,
        desc: String? = null,
        clickable: Boolean = false,
        scrollable: Boolean = false,
        password: Boolean = false,
        visible: Boolean = true,
        bounds: Rect4 = Rect4(0, id * 100, 400, id * 100 + 80),
    ) = UiElement(id, parentId, className, viewId, text, desc, clickable, scrollable, password, visible, bounds)

    @Test
    fun matchesTextAnyCaseInsensitiveAndTrimmed() {
        val snap = ScreenSnapshot("com.android.settings", listOf(el(0, text = "  display  ", clickable = true)), 0L)
        val matched = Matcher.findMatch(snap, ElementMatcher(textAny = listOf("Display", "डिस्प्ले")))
        assertEquals(0, matched?.id)
    }

    @Test
    fun matchesTextAnyOrDescAnyWhenBothPresent() {
        val snap = ScreenSnapshot(
            "com.launcher",
            listOf(
                el(0, text = null, desc = "सेटिंग्स", clickable = true),
                el(1, text = "Settings", desc = null, clickable = true),
            ),
            0L,
        )
        val m = ElementMatcher(textAny = listOf("Settings"), descAny = listOf("सेटिंग्स"))
        assertEquals(0, Matcher.findMatch(snap, m)?.id)
        assertEquals(1, Matcher.findMatch(snap, m.copy(index = 1))?.id)
    }

    @Test
    fun matchesTextContainsAndViewId() {
        val snap = ScreenSnapshot(
            "com.android.settings",
            listOf(
                el(0, viewId = "com.android.settings:id/title", text = "Display size and text", clickable = true),
                el(1, viewId = "com.android.settings:id/other", text = "Display size and text", clickable = true),
            ),
            0L,
        )
        val matched = Matcher.findMatch(
            snap,
            ElementMatcher(viewId = "com.android.settings:id/title", textContains = "SIZE AND"),
        )
        assertEquals(0, matched?.id)
    }

    @Test
    fun skipsInvisibleElementsAndSupportsIndex() {
        val snap = ScreenSnapshot(
            "com.android.settings",
            listOf(
                el(0, text = "Font size", visible = false, clickable = true),
                el(1, text = "Font size", visible = true, clickable = true),
                el(2, text = "Font size", visible = true, clickable = true),
            ),
            0L,
        )
        assertEquals(1, Matcher.findMatch(snap, ElementMatcher(textAny = listOf("Font size")))?.id)
        assertEquals(2, Matcher.findMatch(snap, ElementMatcher(textAny = listOf("Font size"), index = 1))?.id)
        assertNull(Matcher.findMatch(snap, ElementMatcher(textAny = listOf("Font size"), index = 2)))
    }

    @Test
    fun ringFallsBackToNearestClickableAncestor() {
        val snap = ScreenSnapshot(
            "com.android.settings",
            listOf(
                el(0, parentId = null, className = "android.widget.LinearLayout", clickable = true),
                el(1, parentId = 0, className = "android.widget.RelativeLayout", clickable = false),
                el(2, parentId = 1, className = "android.widget.TextView", text = "Display", clickable = false),
            ),
            0L,
        )
        val ringTarget = Matcher.findRingTarget(snap, ElementMatcher(textAny = listOf("Display")))
        assertEquals(0, ringTarget?.id)
    }
}
