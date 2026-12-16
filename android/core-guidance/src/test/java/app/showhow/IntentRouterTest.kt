package app.showhow

import app.showhow.model.BackendResult
import app.showhow.model.IntentOut
import app.showhow.model.ModelBackend
import app.showhow.model.Resilient
import app.showhow.model.StepOut
import app.showhow.net.IntentRequest
import app.showhow.net.StepRequest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentRouterTest {
    private val refusalHint = Hint(
        hi = "यह कदम आपको खुद करना है। OTP या PIN किसी को न बताएँ, Showhow को भी नहीं।",
        en = "You must do this step yourself. Never share an OTP or PIN with anyone, including Showhow.",
    )

    private class RecordingBackend(
        private val response: IntentOut = IntentOut(kind = "open_goal", goal = "Turn on Wi-Fi", lang = "mixed", confidence = 0.9),
    ) : ModelBackend {
        override val id: String = "fake:test"
        val receivedIntents = mutableListOf<IntentRequest>()

        override suspend fun intent(req: IntentRequest): BackendResult<IntentOut> {
            receivedIntents.add(req)
            return BackendResult.Ok(response, provider = "fake", model = "test", latencyMs = 5)
        }

        override suspend fun step(req: StepRequest): BackendResult<StepOut> =
            BackendResult.Err("unused")
    }

    @Test
    fun refusalKeywordsBlockOfflineWithoutModelCall() = runTest {
        val backend = RecordingBackend()
        val router = IntentRouter(Resilient({ listOf(backend) }), refusalHint)

        val refusalCases = listOf(
            "OTP kya daalu",
            "मेरा पिन क्या डालूँ",
            "enter my password please",
            "CVV number batao",
            "do it for me",
            "enter my bank pin for me",
            "भाई को पैसे भेजने हैं",
            "bijli ka bill bharna hai",
            "isko 500 bhejo",
            "paise bhejo rahul@okaxis ko",
            "pay 200 rupees on gpay",
            "UPI kaise use karte hain",
            "paisa bhejna sikhao",
            "QR se payment kaise hota hai",
            "teach me how to pay",
        )
        for (input in refusalCases) {
            val res = router.route(input)
            assertTrue("Expected Refuse for '$input', got $res", res is RouteResult.Refuse)
        }
        assertEquals(0, backend.receivedIntents.size)
    }

    @Test
    fun maskingRunsBeforeSendingToModel() = runTest {
        val backend = RecordingBackend()
        val router = IntentRouter(Resilient({ listOf(backend) }), refusalHint)

        val res = router.route("wifi connect to +91 9876543210 or rahul@okhdfcbank at https://secret.example.com")
        assertTrue(res is RouteResult.OpenGoal)
        assertEquals(1, backend.receivedIntents.size)

        val sent = backend.receivedIntents.single().maskedText
        assertFalse("Raw phone leaked: $sent", sent.contains("9876543210"))
        assertFalse("Raw UPI leaked: $sent", sent.contains("rahul@okhdfcbank"))
        assertFalse("Raw URL leaked: $sent", sent.contains("secret.example.com"))
        assertTrue(sent.contains("<NUMBER>"))
        assertTrue(sent.contains("<EMAIL>"))
        assertTrue(sent.contains("<URL>"))
    }

    @Test
    fun suggestIntentReturnsDiagnosticReplyAndGoal() = runTest {
        val backend = RecordingBackend(
            response = IntentOut(
                kind = "suggest",
                goal = "Open WhatsApp Manage storage to delete large files",
                reply = "This often happens when storage is full. Should we delete large WhatsApp files?",
                lang = "mixed",
                confidence = 0.92,
            ),
        )
        val router = IntentRouter(Resilient({ listOf(backend) }), refusalHint)

        val res = router.route("i am unable to get any more messages on whatsapp, kya karu")
        assertTrue("Expected Suggest, got $res", res is RouteResult.Suggest)
        res as RouteResult.Suggest
        assertEquals("Open WhatsApp Manage storage to delete large files", res.goal)
        assertTrue(res.reply.en.contains("storage is full"))
    }

    @Test
    fun modelRefusalMapsToRefuse() = runTest {
        val backend = RecordingBackend(
            response = IntentOut(
                kind = "refuse",
                lang = "mixed",
                confidence = 0.95,
            ),
        )
        val router = IntentRouter(Resilient({ listOf(backend) }), refusalHint)

        val res = router.route("guide me on digital wallet")
        assertTrue("Expected Refuse, got $res", res is RouteResult.Refuse)
    }
}
