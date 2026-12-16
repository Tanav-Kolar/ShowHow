package app.showhow.model

import app.showhow.Hint
import app.showhow.net.IntentRequest
import app.showhow.net.StepRequest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class IntentOut(
    val kind: String, // "open_goal" | "suggest" | "refuse" | "unclear"
    val goal: String? = null,
    val reply: String? = null,
    val lang: String = "en",
    val confidence: Double = 0.0,
)

@Serializable
data class StepOut(
    val action: String, // "point" | "done" | "unsure" | "refuse"
    val n: Int? = null,
    val hint: Hint = Hint(hi = "", en = ""),
    val expected: String = "",
    val confidence: Double = 0.0,
)

sealed interface BackendResult<out T> {
    data class Ok<T>(
        val value: T,
        val provider: String,
        val model: String,
        val latencyMs: Long,
    ) : BackendResult<T>

    data class Err(
        val error: String,
        val provider: String = "",
        val latencyMs: Long = 0L,
    ) : BackendResult<Nothing>
}

interface ModelBackend {
    val id: String // "server:auto", "server:sarvam", "ondevice:gemma"
    val intentTimeoutMs: Long get() = 5_000L
    val stepTimeoutMs: Long get() = 6_000L

    suspend fun intent(req: IntentRequest): BackendResult<IntentOut>
    suspend fun step(req: StepRequest): BackendResult<StepOut>
}
