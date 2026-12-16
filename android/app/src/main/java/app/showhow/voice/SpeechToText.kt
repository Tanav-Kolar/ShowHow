package app.showhow.voice

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.showhow.net.Egress
import app.showhow.net.SttRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import kotlin.coroutines.resume

sealed interface SttResult {
    data class Ok(
        val text: String,
        val lang: String,
        val provider: String,
        val latencyMs: Long,
    ) : SttResult

    data class Error(
        val reason: String,
        val provider: String,
    ) : SttResult
}

interface SpeechToText {
    val id: String // "server:sarvam", "ondevice:android"
    suspend fun transcribe(audio: PcmAudio, langHint: String? = null): SttResult
}

/**
 * Cloud STT via Showhow server -> Sarvam (codemix Hindi/English).
 * Sends WAV in memory only; never stores audio or transcripts.
 */
class ServerStt(
    private val providerName: String = "sarvam",
    private val timeoutMs: Int = 8_000,
) : SpeechToText {
    override val id: String = "server:$providerName"

    override suspend fun transcribe(audio: PcmAudio, langHint: String?): SttResult =
        withContext(Dispatchers.IO) {
            val wav = PcmWav.encode(audio)
            try {
                val env = Egress.stt(
                    req = SttRequest(
                        wavBytes = wav,
                        durationSec = audio.durationSec,
                        langHint = langHint,
                    ),
                    provider = providerName,
                    timeoutMs = timeoutMs,
                )
                val err = env.error
                if (err != null) {
                    SttResult.Error(reason = err, provider = env.provider.ifEmpty { id })
                } else {
                    val text = env.result?.get("text")?.jsonPrimitive?.content.orEmpty().trim()
                    val lang = env.result?.get("lang")?.jsonPrimitive?.content.orEmpty().ifEmpty { "unknown" }
                    if (text.isEmpty()) {
                        SttResult.Error(reason = "empty", provider = env.provider.ifEmpty { id })
                    } else {
                        SttResult.Ok(
                            text = text,
                            lang = lang,
                            provider = env.provider.ifEmpty { id },
                            latencyMs = env.latencyMs,
                        )
                    }
                }
            } finally {
                wav.fill(0)
            }
        }
}

/**
 * On-device Android SpeechRecognizer. Strictly uses createOnDeviceSpeechRecognizer (API 31+)
 * and NEVER silently falls back to a cloud recognizer.
 *
 * On API 33+, feeds in-memory [PcmAudio] via an OS kernel pipe (ParcelFileDescriptor.createPipe)
 * so zero audio bytes ever touch disk.
 */
class OnDeviceStt(
    private val context: Context,
    private val timeoutMs: Long = 8_000L,
) : SpeechToText {
    companion object {
        const val ID = "ondevice:android"

        fun isAvailable(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
            return try {
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            } catch (_: Exception) {
                false
            }
        }
    }

    override val id: String = ID

    override suspend fun transcribe(audio: PcmAudio, langHint: String?): SttResult {
        if (!isAvailable(context)) {
            return SttResult.Error(reason = "unavailable", provider = id)
        }
        val startNs = System.nanoTime()
        val mainHandler = Handler(Looper.getMainLooper())
        val result = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<SttResult> { cont ->
                var recognizer: SpeechRecognizer? = null
                var readFd: ParcelFileDescriptor? = null
                var writeFd: ParcelFileDescriptor? = null

                fun cleanup() {
                    mainHandler.post {
                        runCatching { recognizer?.destroy() }
                        recognizer = null
                    }
                    runCatching { readFd?.close() }
                    runCatching { writeFd?.close() }
                }

                cont.invokeOnCancellation { cleanup() }

                mainHandler.post {
                    try {
                        val pipe = ParcelFileDescriptor.createPipe()
                        readFd = pipe[0]
                        writeFd = pipe[1]

                        // Stream PCM bytes into the in-memory pipe on a background thread and close EOF.
                        val pcmBytes = ByteArray(audio.samples.size * 2)
                        for (i in audio.samples.indices) {
                            val s = audio.samples[i].toInt()
                            pcmBytes[i * 2] = (s and 0xFF).toByte()
                            pcmBytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                        }
                        val writerFd = writeFd
                        Thread {
                            try {
                                ParcelFileDescriptor.AutoCloseOutputStream(writerFd).use { out ->
                                    out.write(pcmBytes)
                                    out.flush()
                                }
                            } catch (_: IOException) {
                            } finally {
                                pcmBytes.fill(0)
                            }
                        }.start()

                        val rec = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                        recognizer = rec
                        rec.setRecognitionListener(object : RecognitionListener {
                            override fun onReadyForSpeech(params: Bundle?) = Unit
                            override fun onBeginningOfSpeech() = Unit
                            override fun onRmsChanged(rmsdB: Float) = Unit
                            override fun onBufferReceived(buffer: ByteArray?) = Unit
                            override fun onEndOfSpeech() = Unit
                            override fun onPartialResults(partialResults: Bundle?) = Unit
                            override fun onEvent(eventType: Int, params: Bundle?) = Unit

                            override fun onError(error: Int) {
                                cleanup()
                                if (cont.isActive) {
                                    cont.resume(SttResult.Error(reason = "ondevice_error_$error", provider = id))
                                }
                            }

                            override fun onResults(results: Bundle?) {
                                val text = results
                                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                    ?.firstOrNull()
                                    .orEmpty()
                                    .trim()
                                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                                cleanup()
                                if (cont.isActive) {
                                    if (text.isEmpty()) {
                                        cont.resume(SttResult.Error(reason = "empty", provider = id))
                                    } else {
                                        cont.resume(
                                            SttResult.Ok(
                                                text = text,
                                                lang = langHint ?: "hi-IN",
                                                provider = id,
                                                latencyMs = elapsedMs,
                                            ),
                                        )
                                    }
                                }
                            }
                        })

                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(
                                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                            )
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, langHint ?: "hi-IN")
                            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readFd)
                                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                                putExtra(
                                    RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING,
                                    AudioFormat.ENCODING_PCM_16BIT,
                                )
                                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, audio.sampleRateHz)
                            }
                        }
                        rec.startListening(intent)
                    } catch (_: Exception) {
                        cleanup()
                        if (cont.isActive) {
                            cont.resume(SttResult.Error(reason = "unavailable", provider = id))
                        }
                    }
                }
            }
        }
        return result ?: SttResult.Error(reason = "timeout", provider = id)
    }
}

/**
 * Fallback chain for STT: tries [primary], then falls back to [fallback] on any error/timeout.
 * Pure Kotlin; unit-tested for fallback ordering.
 */
class ResilientStt(
    private val primary: SpeechToText,
    private val fallback: SpeechToText?,
) : SpeechToText {
    override val id: String = primary.id

    override suspend fun transcribe(audio: PcmAudio, langHint: String?): SttResult {
        val first = primary.transcribe(audio, langHint)
        if (first is SttResult.Ok || fallback == null) return first
        val second = fallback.transcribe(audio, langHint)
        return if (second is SttResult.Ok) second else first
    }
}

/**
 * In-memory STT backend selection for debug picker. Resets to Server (Sarvam) on app restart.
 */
object VoiceRegistry {
    const val SERVER_SARVAM = "server:sarvam"
    const val ON_DEVICE = OnDeviceStt.ID

    var selectedSttId by mutableStateOf(SERVER_SARVAM)
        private set

    fun selectStt(id: String) {
        selectedSttId = if (id == ON_DEVICE) ON_DEVICE else SERVER_SARVAM
    }

    fun buildStt(context: Context): SpeechToText {
        val appCtx = context.applicationContext
        val server = ServerStt()
        val onDevice = OnDeviceStt(appCtx)
        return if (selectedSttId == ON_DEVICE) {
            ResilientStt(primary = onDevice, fallback = null)
        } else {
            ResilientStt(primary = server, fallback = onDevice)
        }
    }
}
