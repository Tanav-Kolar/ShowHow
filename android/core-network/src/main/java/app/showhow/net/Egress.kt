package app.showhow.net

import app.showhow.sanitizer.SanitizedScreen
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

@Serializable
private data class IntentWireBody(
    @SerialName("masked_text") val maskedText: String,
    val lang: String? = null,
    val provider: String? = null,
)

@Serializable
private data class StepWireBody(
    val goal: String,
    val history: List<StepHistoryEntry>,
    val screen: SanitizedScreen,
    val device: String? = null,
    val lang: String? = null,
    val provider: String? = null,
)

@Serializable
private data class TtsWireBody(
    val text: String,
    val lang: String,
    val provider: String? = null,
)

/**
 * The ONLY code in the app allowed to open a network connection (enforced by CI).
 *
 * Public methods accept strictly typed sanitized inputs ([IntentRequest], [StepRequest]).
 * There is intentionally NO overload that accepts a raw ScreenSnapshot, AuditEntry, or arbitrary string payload.
 */
object Egress {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Volatile
    var defaultBaseUrl: String = "http://127.0.0.1:8000"

    /** When true (debug builds only), allows `http://` server URLs (e.g. `127.0.0.1` via adb reverse). */
    @Volatile
    var allowDebugUrlOverride: Boolean = false

    @Volatile
    private var overrideBaseUrl: String? = null

    @Volatile
    var onEgress: ((EgressRecord) -> Unit)? = null

    /** Validates a user-configured server URL. Release builds allow HTTPS only (matches network_security_config). */
    fun isValidBaseUrl(raw: String, allowHttp: Boolean = allowDebugUrlOverride): Boolean {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return true
        val parsed = runCatching { URL(trimmed) }.getOrNull() ?: return false
        val scheme = parsed.protocol.lowercase()
        if (parsed.host.isNullOrBlank()) return false
        return scheme == "https" || (allowHttp && scheme == "http")
    }

    /** Effective server base URL. Blank resets to [defaultBaseUrl]; invalid URLs are ignored. */
    var baseUrl: String
        get() = overrideBaseUrl ?: defaultBaseUrl
        set(value) {
            val trimmed = value.trim().trimEnd('/')
            if (trimmed.isEmpty()) {
                overrideBaseUrl = null
            } else if (isValidBaseUrl(trimmed, allowDebugUrlOverride)) {
                overrideBaseUrl = trimmed
            }
        }

    fun fetchProviders(timeoutMs: Int = 3000): ProvidersResponse? {
        return try {
            val conn = openConnection("${baseUrl.trimEnd('/')}/v1/providers", "GET", timeoutMs)
            try {
                if (conn.responseCode !in 200..299) return null
                val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                json.decodeFromString(ProvidersResponse.serializer(), raw)
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    fun sendIntent(
        req: IntentRequest,
        provider: String? = null,
        timeoutMs: Int = 5000,
    ): ServerEnvelope {
        val bodyJson = json.encodeToString(
            IntentWireBody.serializer(),
            IntentWireBody(maskedText = req.maskedText, lang = req.lang, provider = provider),
        )
        val env = postJson(
            path = "/v1/intent",
            bodyJson = bodyJson,
            timeoutMs = timeoutMs,
            requestedProvider = provider,
        )
        val kind = env.result?.get("kind")?.jsonPrimitive?.content
        val summary = buildSummary(env, outcome = kind)
        onEgress?.invoke(
            EgressRecord(
                kind = "intent",
                packageName = "app.showhow",
                destination = Destination.SERVER,
                payloadJson = bodyJson,
                responseSummary = summary,
                error = env.error,
            ),
        )
        return env
    }

    fun sendStep(
        req: StepRequest,
        provider: String? = null,
        timeoutMs: Int = 6000,
    ): ServerEnvelope {
        val bodyJson = json.encodeToString(
            StepWireBody.serializer(),
            StepWireBody(
                goal = req.goal,
                history = req.history,
                screen = req.screen,
                device = req.device,
                lang = req.lang,
                provider = provider,
            ),
        )
        val env = postJson(
            path = "/v1/step",
            bodyJson = bodyJson,
            timeoutMs = timeoutMs,
            requestedProvider = provider,
        )
        val action = env.result?.get("action")?.jsonPrimitive?.content
        val summary = buildSummary(env, outcome = action)
        onEgress?.invoke(
            EgressRecord(
                kind = "step",
                packageName = req.screen.app,
                destination = Destination.SERVER,
                payloadJson = bodyJson,
                responseSummary = summary,
                error = env.error,
            ),
        )
        return env
    }

    /**
     * Uploads in-memory WAV audio to POST /v1/stt.
     * Privacy: SendLog records ONLY "audio, N.N s", provider, latency, and transcript length —
     * never audio bytes and never transcript text.
     */
    fun stt(
        req: SttRequest,
        provider: String? = null,
        timeoutMs: Int = 8_000,
    ): ServerEnvelope {
        val env = postMultipartAudio(
            path = "/v1/stt",
            wavBytes = req.wavBytes,
            langHint = req.langHint,
            requestedProvider = provider,
            timeoutMs = timeoutMs,
        )
        val textLen = env.result?.get("text")?.jsonPrimitive?.content?.length ?: 0
        val outcome = if (env.error == null) "$textLen chars" else null
        val summary = buildSummary(env, outcome = outcome)
        val durationLabel = String.format(java.util.Locale.US, "audio, %.1f s", req.durationSec)
        onEgress?.invoke(
            EgressRecord(
                kind = "stt",
                packageName = "app.showhow",
                destination = Destination.SERVER,
                payloadJson = durationLabel,
                responseSummary = summary,
                error = env.error,
            ),
        )
        return env
    }

    /**
     * Requests spoken guidance audio from POST /v1/tts (Sarvam Bulbul).
     * Privacy: SendLog records ONLY "tts, N chars", lang, provider, and latency — never hint text or audio.
     */
    fun tts(
        text: String,
        lang: String,
        provider: String? = null,
        timeoutMs: Int = 5_000,
    ): ServerEnvelope {
        val bodyJson = json.encodeToString(
            TtsWireBody.serializer(),
            TtsWireBody(text = text, lang = lang, provider = provider),
        )
        val env = postJson(
            path = "/v1/tts",
            bodyJson = bodyJson,
            timeoutMs = timeoutMs,
            requestedProvider = provider,
        )
        val summary = buildSummary(env, outcome = if (env.error == null) lang else null)
        onEgress?.invoke(
            EgressRecord(
                kind = "tts",
                packageName = "app.showhow",
                destination = Destination.SERVER,
                payloadJson = "tts, ${text.length} chars ($lang)",
                responseSummary = summary,
                error = env.error,
            ),
        )
        return env
    }

    private fun buildSummary(env: ServerEnvelope, outcome: String?): String {
        val parts = mutableListOf<String>()
        if (env.provider.isNotEmpty()) parts.add(env.provider)
        if (env.latencyMs > 0) parts.add("${env.latencyMs} ms")
        if (!outcome.isNullOrEmpty()) parts.add(outcome)
        if (!env.error.isNullOrEmpty()) parts.add("error=${env.error}")
        return parts.joinToString(" · ")
    }

    private fun postJson(
        path: String,
        bodyJson: String,
        timeoutMs: Int,
        requestedProvider: String?,
    ): ServerEnvelope {
        val startNs = System.nanoTime()
        return try {
            val conn = openConnection("${baseUrl.trimEnd('/')}$path", "POST", timeoutMs)
            try {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { out ->
                    out.write(bodyJson.toByteArray(Charsets.UTF_8))
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                if (code !in 200..299) {
                    return ServerEnvelope(
                        result = null,
                        error = "provider_error",
                        provider = requestedProvider.orEmpty(),
                        model = "",
                        latencyMs = elapsedMs,
                        tokensIn = 0,
                        tokensOut = 0,
                    )
                }
                parseEnvelope(raw, elapsedMs, requestedProvider)
            } finally {
                conn.disconnect()
            }
        } catch (_: SocketTimeoutException) {
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            ServerEnvelope(
                result = null,
                error = "timeout",
                provider = requestedProvider.orEmpty(),
                model = "",
                latencyMs = elapsedMs,
                tokensIn = 0,
                tokensOut = 0,
            )
        } catch (_: IOException) {
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            ServerEnvelope(
                result = null,
                error = "provider_error",
                provider = requestedProvider.orEmpty(),
                model = "",
                latencyMs = elapsedMs,
                tokensIn = 0,
                tokensOut = 0,
            )
        }
    }

    private fun postMultipartAudio(
        path: String,
        wavBytes: ByteArray,
        langHint: String?,
        requestedProvider: String?,
        timeoutMs: Int,
    ): ServerEnvelope {
        val startNs = System.nanoTime()
        val boundary = "----ShowhowStt${System.nanoTime()}"
        return try {
            val conn = openConnection("${baseUrl.trimEnd('/')}$path", "POST", timeoutMs)
            try {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                conn.outputStream.use { out ->
                    fun writeField(name: String, value: String) {
                        out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
                        out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray(Charsets.UTF_8))
                        out.write(value.toByteArray(Charsets.UTF_8))
                        out.write("\r\n".toByteArray(Charsets.UTF_8))
                    }
                    if (!langHint.isNullOrBlank()) writeField("lang_hint", langHint)
                    if (!requestedProvider.isNullOrBlank()) writeField("provider", requestedProvider)

                    out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
                    out.write(
                        "Content-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n"
                            .toByteArray(Charsets.UTF_8),
                    )
                    out.write("Content-Type: audio/wav\r\n\r\n".toByteArray(Charsets.UTF_8))
                    out.write(wavBytes)
                    out.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                if (code !in 200..299) {
                    return ServerEnvelope(
                        result = null,
                        error = "provider_error",
                        provider = requestedProvider.orEmpty(),
                        model = "",
                        latencyMs = elapsedMs,
                        tokensIn = 0,
                        tokensOut = 0,
                    )
                }
                parseEnvelope(raw, elapsedMs, requestedProvider)
            } finally {
                conn.disconnect()
            }
        } catch (_: SocketTimeoutException) {
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            ServerEnvelope(
                result = null,
                error = "timeout",
                provider = requestedProvider.orEmpty(),
                model = "",
                latencyMs = elapsedMs,
                tokensIn = 0,
                tokensOut = 0,
            )
        } catch (_: IOException) {
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            ServerEnvelope(
                result = null,
                error = "provider_error",
                provider = requestedProvider.orEmpty(),
                model = "",
                latencyMs = elapsedMs,
                tokensIn = 0,
                tokensOut = 0,
            )
        }
    }

    private fun openConnection(urlString: String, method: String, timeoutMs: Int): HttpURLConnection {
        val conn = URL(urlString).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.setRequestProperty("Accept", "application/json")
        return conn
    }

    private fun parseEnvelope(raw: String, fallbackLatencyMs: Long, requestedProvider: String?): ServerEnvelope {
        return try {
            val obj = json.parseToJsonElement(raw).jsonObject
            val resultEl = obj["result"]
            val resultObj = if (resultEl is JsonObject) resultEl else null
            val errorStr = obj["error"]?.jsonPrimitive?.takeIf { it.isString }?.content
            val provider = obj["provider"]?.jsonPrimitive?.content ?: requestedProvider.orEmpty()
            val model = obj["model"]?.jsonPrimitive?.content ?: ""
            val latencyMs = obj["latency_ms"]?.jsonPrimitive?.longOrNull ?: fallbackLatencyMs
            val tokensObj = obj["tokens"] as? JsonObject
            val tokensIn = tokensObj?.get("in")?.jsonPrimitive?.intOrNull ?: 0
            val tokensOut = tokensObj?.get("out")?.jsonPrimitive?.intOrNull ?: 0
            ServerEnvelope(
                result = resultObj,
                error = errorStr,
                provider = provider,
                model = model,
                latencyMs = latencyMs,
                tokensIn = tokensIn,
                tokensOut = tokensOut,
            )
        } catch (_: Exception) {
            ServerEnvelope(
                result = null,
                error = "invalid",
                provider = requestedProvider.orEmpty(),
                model = "",
                latencyMs = fallbackLatencyMs,
                tokensIn = 0,
                tokensOut = 0,
            )
        }
    }
}
