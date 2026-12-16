package app.showhow

import app.showhow.model.BackendResult
import app.showhow.model.IntentOut
import app.showhow.model.ModelBackend
import app.showhow.model.Resilient
import app.showhow.model.StepOut
import app.showhow.net.IntentRequest
import app.showhow.net.StepRequest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlannerSourceTest {
    private val refusalHint = Hint(hi = "खुद करें", en = "Do this yourself")

    private fun sampleSnapshot(pkg: String = "com.android.settings", label: String = "Wi-Fi"): ScreenSnapshot {
        return ScreenSnapshot(
            packageName = pkg,
            takenAtMs = 1_000L,
            elements = listOf(
                UiElement(
                    id = 42,
                    parentId = null,
                    className = "android.widget.TextView",
                    viewId = "android:id/title",
                    text = label,
                    desc = null,
                    bounds = Rect4(0, 200, 1080, 320),
                    clickable = true,
                    scrollable = false,
                    password = false,
                    visible = true,
                ),
            ),
        )
    }

    private class FakeStepBackend(
        private val handler: suspend (StepRequest) -> StepOut,
    ) : ModelBackend {
        override val id: String = "fake:step"
        var calls = 0

        override suspend fun intent(req: IntentRequest): BackendResult<IntentOut> =
            BackendResult.Err("unused")

        override suspend fun step(req: StepRequest): BackendResult<StepOut> {
            calls++
            return BackendResult.Ok(handler(req), provider = "fake", model = "m", latencyMs = 10)
        }
    }

    @Test
    fun mapsPointDoneRefuseAndCachesBySignature() = runTest {
        val backend = FakeStepBackend {
            StepOut(
                action = "point",
                n = 1,
                hint = Hint("वाई-फ़ाई दबाएँ", "Tap Wi-Fi"),
                expected = "Wi-Fi settings open",
                confidence = 0.9,
            )
        }
        var notified = 0
        val source = PlannerSource(
            goal = "Turn on Wi-Fi",
            resilient = Resilient({ listOf(backend) }),
            scope = this,
            onDecisionReady = { notified++ },
            refusalHint = refusalHint,
        )
        val snap = sampleSnapshot()
        val session = SessionState(flowId = "planner:wifi")

        // First call is async miss -> NotFound (preserveRing=true)
        val first = source.next(session, snap)
        assertTrue(first is StepDecision.NotFound)
        advanceUntilIdle()
        assertEquals(1, notified)

        // Second call hits cache -> Show(targetElementId = 42), no second backend call
        val second = source.next(session, snap)
        assertTrue(second is StepDecision.Show)
        assertEquals(42, (second as StepDecision.Show).targetElementId)
        assertEquals(1, backend.calls)

        // Third call on identical screen still hits cache
        val third = source.next(session, snap)
        assertEquals(second, third)
        assertEquals(1, backend.calls)
    }

    @Test
    fun elementOutsideLocalMapTreatedAsUnsureAndLogsContractViolation() = runTest {
        val backend = FakeStepBackend {
            StepOut(action = "point", n = 99, hint = Hint("दबाएँ", "Tap"), expected = "next", confidence = 0.9)
        }
        val violations = mutableListOf<String>()
        val source = PlannerSource(
            goal = "Turn on Wi-Fi",
            resilient = Resilient({ listOf(backend) }),
            scope = this,
            onDecisionReady = {},
            refusalHint = refusalHint,
            onContractViolation = { violations.add(it) },
        )
        val snap = sampleSnapshot()
        source.next(SessionState("planner:wifi"), snap)
        advanceUntilIdle()

        val decision = source.next(SessionState("planner:wifi"), snap)
        assertTrue(decision is StepDecision.NotFound)
        assertEquals(1, violations.size)
    }

    @Test
    fun mapsDoneAndRefuseCorrectly() = runTest {
        val doneBackend = FakeStepBackend {
            StepOut(action = "done", n = null, hint = Hint("हो गया", "Done"), expected = "", confidence = 0.95)
        }
        val doneSource = PlannerSource("Turn on Wi-Fi", Resilient({ listOf(doneBackend) }), this, {}, refusalHint)
        val snap = sampleSnapshot()
        doneSource.next(SessionState("p"), snap)
        advanceUntilIdle()
        assertEquals(StepDecision.Done, doneSource.next(SessionState("p"), snap))

        val refuseBackend = FakeStepBackend {
            StepOut(action = "refuse", n = null, hint = Hint("", ""), expected = "", confidence = 0.95)
        }
        val refuseSource = PlannerSource("Pay", Resilient({ listOf(refuseBackend) }), this, {}, refusalHint)
        refuseSource.next(SessionState("p"), snap)
        advanceUntilIdle()
        val refuseDecision = refuseSource.next(SessionState("p"), snap)
        assertEquals(StepDecision.Say(refusalHint, endsSession = true), refuseDecision)
    }

    @Test
    fun staleCallIsCancelledWhenScreenChanges() = runTest {
        val backend = FakeStepBackend { req ->
            if (req.screen.elements.first().label == "Screen A") {
                delay(2_000)
                StepOut(action = "point", n = 1, hint = Hint("A", "Tap A"), expected = "", confidence = 0.9)
            } else {
                StepOut(action = "point", n = 1, hint = Hint("B", "Tap B"), expected = "", confidence = 0.9)
            }
        }
        val source = PlannerSource("Goal", Resilient({ listOf(backend) }), this, {}, refusalHint)
        val snapA = sampleSnapshot(label = "Screen A")
        val snapB = sampleSnapshot(label = "Screen B")

        source.next(SessionState("p"), snapA) // starts slow call for A
        source.next(SessionState("p"), snapB) // cancels A, starts B
        advanceUntilIdle()

        val decisionB = source.next(SessionState("p"), snapB)
        assertTrue(decisionB is StepDecision.Show)
        assertEquals("Tap B", (decisionB as StepDecision.Show).hint.en)
    }

    @Test
    fun threeConsecutiveUnsureEndsSessionWithSay() = runTest {
        val backend = FakeStepBackend {
            StepOut(action = "unsure", n = null, hint = Hint("", ""), expected = "", confidence = 0.8)
        }
        val source = PlannerSource("Goal", Resilient({ listOf(backend) }), this, {}, refusalHint)
        val session = SessionState("p")

        // 3 different screens each returning unsure -> 3rd ends session
        for (i in 1..3) {
            val snap = sampleSnapshot(label = "Item $i")
            source.next(session, snap)
            advanceUntilIdle()
            val d = source.next(session, snap)
            if (i < 3) {
                assertTrue("Expected NotFound on unsure #$i, got $d", d is StepDecision.NotFound)
            } else {
                assertTrue("Expected Say(endsSession=true) on unsure #3, got $d", d is StepDecision.Say && d.endsSession)
            }
        }
    }

    @Test
    fun stepLimitEndsSessionWithSay() = runTest {
        var stepNum = 0
        val backend = FakeStepBackend {
            stepNum++
            StepOut(action = "point", n = 1, hint = Hint("दबाएँ $stepNum", "Tap $stepNum"), expected = "next", confidence = 0.9)
        }
        val source = PlannerSource("Goal", Resilient({ listOf(backend) }), this, {}, refusalHint, maxSteps = 2)
        val session = SessionState("p")

        // Step 1
        val snap1 = sampleSnapshot(label = "Step 1")
        source.next(session, snap1)
        advanceUntilIdle()
        assertTrue(source.next(session, snap1) is StepDecision.Show)

        // Step 2
        val snap2 = sampleSnapshot(label = "Step 2")
        source.next(session, snap2)
        advanceUntilIdle()
        assertTrue(source.next(session, snap2) is StepDecision.Show)

        // Screen 3 -> stepCount hits maxSteps=2 -> Say(endsSession = true) without another model call
        val snap3 = sampleSnapshot(label = "Step 3")
        val d3 = source.next(session, snap3)
        assertTrue("Expected Say(endsSession=true), got $d3", d3 is StepDecision.Say && d3.endsSession)
        assertEquals(2, backend.calls)
    }

    @Test
    fun blockedAppReturnsBlockedWithoutCallingBackend() = runTest {
        val backend = FakeStepBackend {
            StepOut(action = "point", n = 1, hint = Hint("x", "x"), expected = "", confidence = 0.9)
        }
        val source = PlannerSource("Goal", Resilient({ listOf(backend) }), this, {}, refusalHint)
        val upiSnap = sampleSnapshot(pkg = "com.phonepe.app", label = "Pay")
        val decision = source.next(SessionState("p"), upiSnap)
        assertEquals(StepDecision.Blocked, decision)
        assertEquals(0, backend.calls)
    }

    @Test
    fun rapidUnsureBurstWithCustomHintDoesNotBailOutEarly() = runTest {
        var fakeNow = 10_000L
        val backend = FakeStepBackend {
            StepOut(
                action = "unsure",
                n = null,
                hint = Hint("ऊपर से नीचे खिसकाएँ", "Slide down from the top"),
                expected = "Quick Settings",
                confidence = 0.7,
            )
        }
        val source = PlannerSource(
            goal = "Increase brightness",
            resilient = Resilient({ listOf(backend) }),
            scope = this,
            onDecisionReady = {},
            refusalHint = refusalHint,
            nowMs = { fakeNow },
        )
        val session = SessionState("p")

        // 5 rapid transition frames 400 ms apart should NOT burn through the 3-unsure cap
        for (i in 1..5) {
            val snap = sampleSnapshot(label = "Frame $i")
            source.next(session, snap)
            advanceUntilIdle()
            val d = source.next(session, snap)
            assertTrue("Should not bail out during transition burst #$i, got $d", d is StepDecision.NotFound)
            fakeNow += 400L
        }
    }

    @Test
    fun sliderProgressChangeCompletesPlannerSession() = runTest {
        val backend = FakeStepBackend {
            StepOut(
                action = "point",
                n = 1,
                hint = Hint("दाईं ओर खिसकाएँ", "Slide right to increase"),
                expected = "Brightness increases",
                confidence = 0.95,
            )
        }
        val source = PlannerSource(
            goal = "Increase brightness",
            resilient = Resilient({ listOf(backend) }),
            scope = this,
            onDecisionReady = {},
            refusalHint = refusalHint,
        )
        val session = SessionState("p")
        val beforeSlide = ScreenSnapshot(
            packageName = "com.android.systemui",
            elements = listOf(
                UiElement(
                    id = 0,
                    parentId = null,
                    className = "android.widget.SeekBar",
                    viewId = null,
                    text = null,
                    desc = "Display brightness",
                    clickable = false,
                    scrollable = false,
                    password = false,
                    visible = true,
                    bounds = Rect4(40, 120, 1000, 220),
                    rangePercent = 35,
                ),
            ),
            takenAtMs = 1_000L,
        )
        source.next(session, beforeSlide)
        advanceUntilIdle()
        val first = source.next(session, beforeSlide)
        assertTrue("Expected Show on slider, got $first", first is StepDecision.Show)

        // User drags slider from 35% -> 80%
        val afterSlide = beforeSlide.copy(
            elements = listOf(beforeSlide.elements[0].copy(rangePercent = 80)),
            takenAtMs = 2_000L,
        )
        val done = source.next(session, afterSlide)
        assertEquals(StepDecision.Done, done)
        assertEquals(1, backend.calls) // Completed deterministically with zero extra LLM calls
    }

    @Test
    fun cacheHitReResolvesTargetElementIdWhenHiddenNodesShift() = runTest {
        val backend = FakeStepBackend {
            StepOut(
                action = "point",
                n = 1,
                hint = Hint("अटैच पर दबाएँ", "Tap Attach"),
                expected = "Attachment sheet opens",
                confidence = 0.95,
            )
        }
        val source = PlannerSource(
            goal = "Send a photo on WhatsApp",
            resilient = Resilient({ listOf(backend) }),
            scope = this,
            onDecisionReady = {},
            refusalHint = refusalHint,
        )
        val session = SessionState("p")
        val attachNode = UiElement(
            id = 5,
            parentId = null,
            className = "android.widget.ImageButton",
            viewId = "com.whatsapp:id/input_attach_button",
            text = null,
            desc = "Attach",
            clickable = true,
            scrollable = false,
            password = false,
            visible = true,
            bounds = Rect4(700, 2100, 800, 2200),
        )
        val snap1 = ScreenSnapshot("com.whatsapp", listOf(attachNode), 1_000L)
        source.next(session, snap1)
        advanceUntilIdle()
        val first = source.next(session, snap1) as StepDecision.Show
        assertEquals(5, first.targetElementId)

        // Keyboard closes -> hidden nodes change -> Attach now has id = 19, same sanitized payload
        val snap2 = ScreenSnapshot("com.whatsapp", listOf(attachNode.copy(id = 19)), 2_000L)
        val second = source.next(session, snap2) as StepDecision.Show
        assertEquals(19, second.targetElementId)
        assertEquals(1, backend.calls) // Still served from cache, no extra LLM call
    }

    @Test
    fun whatsappGalleryHoldsUntilSendAppearsThenCompletesOnSendTap() = runTest {
        val backend = FakeStepBackend {
            StepOut(
                action = "point",
                n = 1,
                hint = Hint("अटैच पर दबाएँ", "Tap Attach"),
                expected = "Attachment sheet opens",
                confidence = 0.95,
            )
        }
        val source = PlannerSource(
            goal = "Send a photo on WhatsApp",
            resilient = Resilient({ listOf(backend) }),
            scope = this,
            onDecisionReady = {},
            refusalHint = refusalHint,
        )
        val session = SessionState("p")
        val chatWithAttach = ScreenSnapshot(
            packageName = "com.whatsapp",
            elements = listOf(
                UiElement(
                    id = 1,
                    parentId = null,
                    className = "android.widget.ImageButton",
                    viewId = "com.whatsapp:id/input_attach_button",
                    text = null,
                    desc = "Attach",
                    clickable = true,
                    scrollable = false,
                    password = false,
                    visible = true,
                    bounds = Rect4(700, 2100, 800, 2200),
                ),
            ),
            takenAtMs = 1_000L,
        )

        // 1. User taps Gallery in WhatsApp
        val afterGalleryTap = source.onInteraction(
            session,
            chatWithAttach,
            UiInteraction(
                kind = InteractionKind.CLICK,
                className = "android.widget.Button",
                viewId = "com.whatsapp:id/pickfiletype_gallery_holder",
                text = "Gallery",
                desc = "Gallery",
                bounds = Rect4(100, 1400, 300, 1600),
            ),
        )
        assertTrue(afterGalleryTap is StepDecision.NotFound)

        // 2. While Photo Picker is open, background chat Attach button is still visible ->
        // must NOT ring Attach or call LLM; holds calmly on "Tap the photo you want to send"
        val whilePicking = source.next(session, chatWithAttach)
        assertTrue("Expected NotFound hold, got $whilePicking", whilePicking is StepDecision.NotFound)
        assertEquals(0, backend.calls)

        // 3. User selects photo -> preview screen appears with green Send button -> rings Send!
        val previewWithSend = ScreenSnapshot(
            packageName = "com.whatsapp",
            elements = listOf(
                UiElement(
                    id = 42,
                    parentId = null,
                    className = "android.widget.ImageButton",
                    viewId = "com.whatsapp:id/send",
                    text = null,
                    desc = "Send",
                    clickable = true,
                    scrollable = false,
                    password = false,
                    visible = true,
                    bounds = Rect4(900, 2050, 1040, 2190),
                ),
            ),
            takenAtMs = 2_000L,
        )
        val ringSend = source.next(session, previewWithSend) as StepDecision.Show
        assertEquals(42, ringSend.targetElementId)
        assertTrue(ringSend.isLast)
        assertEquals(0, backend.calls)

        // 4. User taps Send -> completes immediately!
        val done = source.onInteraction(
            session,
            previewWithSend,
            UiInteraction(
                kind = InteractionKind.CLICK,
                className = "android.widget.ImageButton",
                viewId = "com.whatsapp:id/send",
                text = null,
                desc = "Send",
                bounds = Rect4(900, 2050, 1040, 2190),
            ),
        )
        assertEquals(StepDecision.Done, done)
    }

    @Test
    fun openingWrongAppMidPlannerSessionReturnsOffPathAndResumesOnReturn() = runTest {
        val backend = FakeStepBackend {
            StepOut(
                action = "point",
                n = 1,
                hint = Hint("अटैच पर दबाएँ", "Tap Attach"),
                expected = "Attachment sheet opens",
                confidence = 0.95,
            )
        }
        val source = PlannerSource(
            goal = "Send a photo on WhatsApp",
            resilient = Resilient({ listOf(backend) }),
            scope = this,
            onDecisionReady = {},
            refusalHint = refusalHint,
        )
        val session = SessionState("p")
        val whatsappScreen = ScreenSnapshot(
            packageName = "com.whatsapp",
            elements = listOf(
                UiElement(
                    id = 1,
                    parentId = null,
                    className = "android.widget.ImageButton",
                    viewId = "com.whatsapp:id/input_attach_button",
                    text = null,
                    desc = "Attach",
                    clickable = true,
                    scrollable = false,
                    password = false,
                    visible = true,
                    bounds = Rect4(700, 2100, 800, 2200),
                ),
            ),
            takenAtMs = 1_000L,
        )
        source.next(session, whatsappScreen)
        advanceUntilIdle()
        val shown = source.next(session, whatsappScreen)
        assertTrue("Expected Show in WhatsApp, got $shown", shown is StepDecision.Show)
        assertEquals(1, backend.calls)

        // User accidentally switches to Chrome -> OffPath immediately with zero LLM calls!
        val chromeScreen = ScreenSnapshot(
            packageName = "com.android.chrome",
            elements = listOf(
                UiElement(
                    id = 1,
                    parentId = null,
                    className = "android.widget.EditText",
                    viewId = "com.android.chrome:id/url_bar",
                    text = "Search",
                    desc = null,
                    clickable = true,
                    scrollable = false,
                    password = false,
                    visible = true,
                    bounds = Rect4(50, 100, 900, 200),
                ),
            ),
            takenAtMs = 2_000L,
        )
        assertEquals(StepDecision.OffPath, source.next(session, chromeScreen))
        assertEquals(1, backend.calls) // Zero extra LLM calls while off-path

        // User taps Back and returns to WhatsApp -> resumes cleanly!
        val resumed = source.next(session, whatsappScreen)
        assertTrue("Expected Show on return to WhatsApp, got $resumed", resumed is StepDecision.Show)
    }
}
