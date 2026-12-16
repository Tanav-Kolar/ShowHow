package app.showhow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepEngineTest {
    private fun snap(pkg: String, vararg elements: UiElement) =
        ScreenSnapshot(pkg, elements.toList(), takenAtMs = 1_000L)

    private fun el(
        id: Int,
        text: String? = null,
        clickable: Boolean = true,
        scrollable: Boolean = false,
        bounds: Rect4 = Rect4(10, id * 100 + 10, 400, id * 100 + 90),
    ) = UiElement(
        id = id,
        parentId = null,
        className = "android.widget.TextView",
        viewId = null,
        text = text,
        desc = null,
        clickable = clickable,
        scrollable = scrollable,
        password = false,
        visible = true,
        bounds = bounds,
    )

    @Test
    fun tracksSessionHistoryAndStopsOnDoneOrEndingSay() {
        val decisions = ArrayDeque(
            listOf(
                StepDecision.Show(
                    stepId = "step-1",
                    targetElementId = 0,
                    hint = Hint("Display दबाएँ", "Tap Display"),
                    isLast = false,
                ),
                StepDecision.NotFound(
                    stepId = "step-2",
                    hint = Hint("नीचे स्क्रॉल करें", "Scroll down"),
                    canScroll = true,
                ),
                StepDecision.Done,
            ),
        )
        val stubSource = object : StepSource {
            override fun next(session: SessionState, screen: ScreenSnapshot): StepDecision =
                decisions.removeFirst()

            override fun onInteraction(
                session: SessionState,
                screen: ScreenSnapshot,
                interaction: UiInteraction,
            ): StepDecision? =
                if (interaction.text == "Complete") StepDecision.Done else null
        }

        val engine = StepEngine(flowId = "planner:text-size", source = stubSource)
        assertTrue(engine.isActive)

        val d0 = engine.onSnapshot(snap("com.android.settings", el(0, "Display")))
        assertTrue(d0 is StepDecision.Show)
        assertEquals(listOf("step-1"), engine.session.history)
        assertTrue(engine.isActive)

        val d1 = engine.onSnapshot(snap("com.android.settings", el(0, "Battery", scrollable = true)))
        assertTrue(d1 is StepDecision.NotFound && d1.canScroll)
        assertTrue(engine.isActive)

        val d2 = engine.onSnapshot(snap("com.android.settings", el(0, "Font size")))
        assertEquals(StepDecision.Done, d2)
        assertFalse(engine.isActive)

        // Further snapshots after completion do not advance
        assertEquals(StepDecision.Done, engine.onSnapshot(snap("com.android.settings", el(0, "Other"))))
    }

    @Test
    fun onInteractionCompletesSessionAndStopDeactivatesEngine() {
        val stubSource = object : StepSource {
            override fun next(session: SessionState, screen: ScreenSnapshot): StepDecision =
                StepDecision.Show(
                    stepId = "step-1",
                    targetElementId = 0,
                    hint = Hint("Save दबाएँ", "Tap Save"),
                    isLast = true,
                )

            override fun onInteraction(
                session: SessionState,
                screen: ScreenSnapshot,
                interaction: UiInteraction,
            ): StepDecision? =
                if (interaction.text == "Save") StepDecision.Done else null
        }

        val engine = StepEngine("planner:save", stubSource)
        assertNull(
            engine.onInteraction(
                UiInteraction(
                    kind = InteractionKind.CLICK,
                    className = "android.widget.Button",
                    viewId = null,
                    text = "Save",
                    desc = null,
                    bounds = Rect4(0, 0, 100, 100),
                ),
            ),
        ) // No snapshot yet

        engine.onSnapshot(snap("com.android.settings", el(0, "Save")))
        val done = engine.onInteraction(
            UiInteraction(
                kind = InteractionKind.CLICK,
                className = "android.widget.Button",
                viewId = null,
                text = "Save",
                desc = null,
                bounds = Rect4(0, 0, 100, 100),
            ),
        )
        assertEquals(StepDecision.Done, done)
        assertFalse(engine.isActive)

        val sayEngine = StepEngine(
            "planner:say",
            object : StepSource {
                override fun next(session: SessionState, screen: ScreenSnapshot): StepDecision =
                    StepDecision.Say(Hint("रुका", "Stopped"), endsSession = true)
            },
        )
        val say = sayEngine.onSnapshot(snap("com.android.settings", el(0, "Display")))
        assertTrue(say is StepDecision.Say && say.endsSession)
        assertFalse(sayEngine.isActive)
    }
}
