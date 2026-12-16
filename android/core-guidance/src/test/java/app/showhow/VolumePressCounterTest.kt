package app.showhow

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumePressCounterTest {
    @Test fun threePressesInsideWindowTrigger() {
        val c = VolumePressCounter()
        assertFalse(c.onPress(0)); assertFalse(c.onPress(500)); assertTrue(c.onPress(1000))
    }

    @Test fun windowBoundaryIsInclusive() {
        assertTrue(VolumePressCounter().run { onPress(0); onPress(600); onPress(1200) })
        assertFalse(VolumePressCounter().run { onPress(0); onPress(600); onPress(1201) })
    }

    @Test fun slowPressesNeverTrigger() {
        val c = VolumePressCounter()
        assertFalse((0..10).any { c.onPress(it * 700L) })
    }

    @Test fun resetsAfterTrigger() {
        val c = VolumePressCounter()
        c.onPress(0); c.onPress(100); assertTrue(c.onPress(200))
        assertFalse(c.onPress(300))
    }
}
