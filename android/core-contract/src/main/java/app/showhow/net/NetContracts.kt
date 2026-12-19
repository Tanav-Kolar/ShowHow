package app.showhow.net

import app.showhow.sanitizer.SanitizedScreen
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

enum class Destination {
    NONE,
    SERVER,
    ON_DEVICE,
}

@Serializable
data class IntentRequest(
    @SerialName("masked_text") val maskedText: String,
    val lang: String? = null,
)

@Serializable
data class StepHistoryEntry(
    @SerialName("hint_en") val hintEn: String,
    @SerialName("changed_as_expected") val changedAsExpected: Boolean,
)

@Serializable
data class StepRequest(
    val goal: String,
    val history: List<StepHistoryEntry>,
    val screen: SanitizedScreen,
    val device: String? = null,
    val lang: String? = null,
)

/** Strictly typed STT payload. Holds WAV bytes in memory only; never logged or persisted. */
class SttRequest(
    val wavBytes: ByteArray,
    val durationSec: Float,
    val langHint: String? = null,
)

@Serializable
data class ProviderInfo(
    val name: String,
    val model: String,
    @SerialName("timeout_s") val timeoutS: Double = 6.0,
    val languages: List<String> = emptyList(),
)

@Serializable
data class VoiceProviderInfo(
    val name: String,
    val model: String,
    val languages: List<String> = emptyList(),
)

@Serializable
data class ProvidersResponse(
    val default: String? = null,
    val fallback: List<String> = emptyList(),
    val providers: List<ProviderInfo> = emptyList(),
    val stt: List<VoiceProviderInfo> = emptyList(),
    val tts: List<VoiceProviderInfo> = emptyList(),
)

data class ServerEnvelope(
    val result: JsonObject?,
    val error: String?,
    val provider: String,
    val model: String,
    val latencyMs: Long,
    val tokensIn: Int,
    val tokensOut: Int,
)

data class EgressRecord(
    val kind: String,
    val packageName: String,
    val destination: Destination,
    val payloadJson: String,
    val responseSummary: String?,
    val error: String?,
)
