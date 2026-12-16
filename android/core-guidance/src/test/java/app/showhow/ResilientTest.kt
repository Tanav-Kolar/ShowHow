package app.showhow

import app.showhow.model.BackendResult
import app.showhow.model.IntentOut
import app.showhow.model.ModelBackend
import app.showhow.model.Resilient
import app.showhow.model.StepOut
import app.showhow.net.IntentRequest
import app.showhow.net.StepRequest
import app.showhow.sanitizer.SanitizedScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResilientTest {
    private class StubBackend(
        override val id: String,
        private val intentHandler: suspend (IntentRequest) -> BackendResult<IntentOut>,
        private val stepHandler: suspend (StepRequest) -> BackendResult<StepOut> = { BackendResult.Err("unused") },
    ) : ModelBackend {
        var calls = 0

        override suspend fun intent(req: IntentRequest): BackendResult<IntentOut> {
            calls++
            return intentHandler(req)
        }

        override suspend fun step(req: StepRequest): BackendResult<StepOut> {
            calls++
            return stepHandler(req)
        }
    }

    private val sampleIntentReq = IntentRequest(maskedText = "wifi on karna hai")
    private val sampleStepReq = StepRequest(
        goal = "Turn on Wi-Fi",
        history = emptyList(),
        screen = SanitizedScreen(app = "com.android.settings", elements = emptyList(), truncated = false),
    )

    @Test
    fun fallbackOrderSkipsDuplicatesAndUsesNextBackend() = runTest {
        val primary = StubBackend("server:sarvam", intentHandler = { BackendResult.Err("timeout") })
        val duplicate = StubBackend("server:sarvam", intentHandler = { BackendResult.Err("should_not_run") })
        val auto = StubBackend(
            "server:auto",
            intentHandler = {
                BackendResult.Ok(
                    IntentOut(kind = "open_goal", goal = "Turn on Wi-Fi", lang = "mixed", confidence = 0.85),
                    provider = "gemini",
                    model = "gemini-2.5-flash",
                    latencyMs = 120,
                )
            },
        )
        val onDevice = StubBackend("ondevice:gemma", intentHandler = { BackendResult.Err("should_not_run") })

        val resilient = Resilient(chainProvider = { listOf(primary, duplicate, auto, onDevice) })
        val out = resilient.intent(sampleIntentReq)

        assertEquals("open_goal", out.kind)
        assertEquals("Turn on Wi-Fi", out.goal)
        assertEquals(1, primary.calls)
        assertEquals(0, duplicate.calls)
        assertEquals(1, auto.calls)
        assertEquals(0, onDevice.calls)
    }

    @Test
    fun circuitBreakerSkipsBackendAfterTwoConsecutiveFailures() = runTest {
        val flaky = StubBackend("server:flaky", intentHandler = { BackendResult.Err("provider_error") })
        val backup = StubBackend(
            "server:auto",
            intentHandler = {
                BackendResult.Ok(
                    IntentOut(kind = "open_goal", goal = "Open Wi-Fi", lang = "en", confidence = 0.9),
                    provider = "auto",
                    model = "m",
                    latencyMs = 50,
                )
            },
        )

        val resilient = Resilient(chainProvider = { listOf(flaky, backup) })
        resilient.intent(sampleIntentReq) // failure 1
        assertFalse(resilient.isTripped("server:flaky"))
        resilient.intent(sampleIntentReq) // failure 2 -> tripped
        assertTrue(resilient.isTripped("server:flaky"))

        resilient.intent(sampleIntentReq) // flaky must be skipped now
        assertEquals(2, flaky.calls)
        assertEquals(3, backup.calls)
    }

    @Test
    fun confidenceBelowThresholdDowngradesToUnclearAndUnsure() = runTest {
        val lowConf = StubBackend(
            "server:auto",
            intentHandler = {
                BackendResult.Ok(
                    IntentOut(kind = "open_goal", goal = "Maybe Wi-Fi", lang = "en", confidence = 0.49),
                    provider = "auto",
                    model = "m",
                    latencyMs = 40,
                )
            },
            stepHandler = {
                BackendResult.Ok(
                    StepOut(action = "point", n = 1, hint = Hint("दबाएँ", "Tap"), expected = "next", confidence = 0.3),
                    provider = "auto",
                    model = "m",
                    latencyMs = 40,
                )
            },
        )
        val resilient = Resilient(chainProvider = { listOf(lowConf) })

        assertEquals("unclear", resilient.intent(sampleIntentReq).kind)
        assertEquals("unsure", resilient.step(sampleStepReq).action)
    }

    @Test
    fun totalFailureReturnsSafeUnclearAndUnsure() = runTest {
        val dead = StubBackend("server:auto", intentHandler = { BackendResult.Err("timeout") })
        val resilient = Resilient(chainProvider = { listOf(dead) })

        assertEquals("unclear", resilient.intent(sampleIntentReq).kind)
        assertEquals("unsure", resilient.step(sampleStepReq).action)
    }
}
