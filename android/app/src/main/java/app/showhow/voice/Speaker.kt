package app.showhow.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.showhow.AppLang
import app.showhow.Hint
import app.showhow.Prefs
import app.showhow.net.Egress
import app.showhow.textFor
import kotlinx.serialization.json.jsonPrimitive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

interface Speaker {
    val id: String
    fun speak(hint: Hint)
    fun stop()
}

/**
 * Pure-Kotlin speak-only-on-change guard.
 * Prevents re-speaking when the highlight ring merely repositions on scroll, while still
 * speaking whenever the step id OR the effective message changes.
 */
class SpeakDeduper {
    private var lastKey: String? = null

    fun shouldSpeak(key: String, hint: Hint): Boolean {
        val signature = "$key|${hint.hi}|${hint.en}"
        if (signature == lastKey) return false
        lastKey = signature
        return true
    }

    fun reset() {
        lastKey = null
    }
}

/**
 * On-device Android TextToSpeech (offline fallback Speaker).
 * - Uses USAGE_ASSISTANCE_ACCESSIBILITY so speech is heard over the app underneath.
 * - Dynamically follows [Prefs.currentLang] on every speak() call.
 */
class AndroidTts(context: Context) : Speaker {
    companion object {
        const val ID = "ondevice:android_tts"
        const val INDIC_SPEECH_RATE = 0.88f
        const val ENGLISH_SPEECH_RATE = 0.95f
    }

    override val id: String = ID

    @Volatile
    private var ready = false
    private val speakingFlag = AtomicBoolean(false)
    private val utteranceCounter = AtomicLong(0L)
    private val pendingCallbacks = ConcurrentHashMap<String, () -> Unit>()
    @Volatile
    private var queuedBeforeReady: Triple<Hint, Float?, (() -> Unit)?>? = null

    /** Observable for SetupActivity/MainActivity to display a non-blocking offline voice-pack note if absent. */
    var hindiVoiceAvailable by mutableStateOf(true)
        private set

    val isSpeaking: Boolean
        get() = speakingFlag.get()

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            configureEngine()
            ready = true
            queuedBeforeReady?.let { (hint, rate, cb) ->
                queuedBeforeReady = null
                speak(hint, speechRateOverride = rate, onDone = cb)
            }
        }
    }

    private fun configureEngine() {
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                speakingFlag.set(true)
            }

            override fun onDone(utteranceId: String?) {
                speakingFlag.set(false)
                utteranceId?.let { pendingCallbacks.remove(it)?.invoke() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                speakingFlag.set(false)
                utteranceId?.let { pendingCallbacks.remove(it)?.invoke() }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                speakingFlag.set(false)
                utteranceId?.let { pendingCallbacks.remove(it)?.invoke() }
            }
        })

        val lang = Prefs.currentLang
        val hiRes = tts.isLanguageAvailable(lang.toJavaLocale())
        hindiVoiceAvailable = hiRes >= TextToSpeech.LANG_AVAILABLE
    }

    override fun speak(hint: Hint) {
        speak(hint, speechRateOverride = null, onDone = null)
    }

    fun speak(hint: Hint, onDone: (() -> Unit)?) {
        speak(hint, speechRateOverride = null, onDone = onDone)
    }

    fun speak(hint: Hint, speechRateOverride: Float?, onDone: (() -> Unit)?) {
        if (!ready) {
            queuedBeforeReady = Triple(hint, speechRateOverride, onDone)
            return
        }
        val lang = Prefs.currentLang
        val targetLocale = lang.toJavaLocale()
        val available = tts.isLanguageAvailable(targetLocale) >= TextToSpeech.LANG_AVAILABLE
        hindiVoiceAvailable = available

        val text = if (available || lang == AppLang.EN) {
            tts.language = if (lang == AppLang.EN) Locale.US else targetLocale
            tts.setSpeechRate(speechRateOverride ?: if (lang == AppLang.EN) ENGLISH_SPEECH_RATE else INDIC_SPEECH_RATE)
            hint.textFor(lang)
        } else {
            tts.language = Locale.US
            tts.setSpeechRate(speechRateOverride ?: ENGLISH_SPEECH_RATE)
            hint.en.ifBlank { hint.hi }
        }

        if (text.isBlank()) {
            onDone?.invoke()
            return
        }
        val uid = "sh_${utteranceCounter.incrementAndGet()}"
        pendingCallbacks.clear()
        if (onDone != null) {
            pendingCallbacks[uid] = onDone
        }
        speakingFlag.set(true)
        val params = Bundle()
        val result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, uid)
        if (result != TextToSpeech.SUCCESS) {
            speakingFlag.set(false)
            pendingCallbacks.remove(uid)?.invoke()
        }
    }

    override fun stop() {
        queuedBeforeReady = null
        pendingCallbacks.clear()
        speakingFlag.set(false)
        runCatching { tts.stop() }
    }

    fun shutdown() {
        stop()
        runCatching { tts.shutdown() }
    }
}

/**
 * Primary multi-lingual speaker using Sarvam Bulbul TTS via POST /v1/tts (DEC-046),
 * playing decoded WAV directly from RAM via [AudioTrack] (zero temp files) with automatic
 * fallback to [AndroidTts] when offline or on error/timeout.
 */
class SarvamBulbulSpeaker(
    private val fallback: AndroidTts,
) : Speaker {
    companion object {
        const val ID = "server:sarvam_bulbul"
    }

    override val id: String = ID

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val generation = AtomicLong(0L)
    private val speakingFlag = AtomicBoolean(false)

    @Volatile
    private var activeTrack: AudioTrack? = null

    val isSpeaking: Boolean
        get() = speakingFlag.get() || fallback.isSpeaking

    val hindiVoiceAvailable: Boolean
        get() = fallback.hindiVoiceAvailable

    override fun speak(hint: Hint) {
        speak(hint, speechRateOverride = null, onDone = null)
    }

    fun speak(hint: Hint, onDone: (() -> Unit)?) {
        speak(hint, speechRateOverride = null, onDone = onDone)
    }

    fun speak(hint: Hint, speechRateOverride: Float?, onDone: (() -> Unit)?) {
        val lang = Prefs.currentLang
        val text = hint.textFor(lang).trim()
        if (text.isBlank()) {
            onDone?.invoke()
            return
        }
        val token = generation.incrementAndGet()
        stopActiveTrack()
        fallback.stop()

        executor.execute {
            if (generation.get() != token) return@execute
            val env = Egress.tts(text = text, lang = lang.bcp47, timeoutMs = 4_500)
            if (generation.get() != token) return@execute
            val b64 = env.result?.get("audio_base64")?.jsonPrimitive?.content
            val wav = if (env.error == null && !b64.isNullOrBlank()) {
                runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
            } else {
                null
            }
            if (wav == null || !playWavInMemory(wav, token, speechRateOverride)) {
                if (generation.get() == token) {
                    fallback.speak(hint, speechRateOverride = speechRateOverride, onDone = onDone)
                }
                return@execute
            }
            if (generation.get() == token) {
                onDone?.invoke()
            }
        }
    }

    override fun stop() {
        generation.incrementAndGet()
        stopActiveTrack()
        fallback.stop()
    }

    fun shutdown() {
        stop()
        executor.shutdownNow()
        fallback.shutdown()
    }

    private fun stopActiveTrack() {
        speakingFlag.set(false)
        val t = activeTrack
        activeTrack = null
        if (t != null) {
            runCatching { t.pause() }
            runCatching { t.flush() }
            runCatching { t.stop() }
            runCatching { t.release() }
        }
    }

    private fun playWavInMemory(wav: ByteArray, token: Long, speechRateOverride: Float? = null): Boolean {
        val parsed = parsePcmWav(wav) ?: return false
        val channelMask = if (parsed.channels == 1) {
            AudioFormat.CHANNEL_OUT_MONO
        } else {
            AudioFormat.CHANNEL_OUT_STEREO
        }
        val encoding = if (parsed.bitsPerSample == 8) {
            AudioFormat.ENCODING_PCM_8BIT
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
        val minBuf = AudioTrack.getMinBufferSize(parsed.sampleRate, channelMask, encoding)
            .coerceAtLeast(4096)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(parsed.sampleRate)
            .setChannelMask(channelMask)
            .setEncoding(encoding)
            .build()

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return false

        return try {
            if (generation.get() != token) {
                track.release()
                return true
            }
            activeTrack = track
            speakingFlag.set(true)
            if (speechRateOverride != null) {
                runCatching {
                    track.playbackParams = PlaybackParams().setSpeed(speechRateOverride.coerceIn(0.5f, 1.5f))
                }
            }
            track.play()
            var offset = parsed.dataOffset
            val end = (parsed.dataOffset + parsed.dataLength).coerceAtMost(wav.size)
            while (offset < end && generation.get() == token) {
                val chunk = (end - offset).coerceAtMost(minBuf)
                val written = track.write(wav, offset, chunk)
                if (written <= 0) break
                offset += written
            }
            if (generation.get() == token) {
                runCatching { track.stop() }
            }
            true
        } catch (_: Exception) {
            false
        } finally {
            speakingFlag.set(false)
            if (activeTrack === track) activeTrack = null
            runCatching { track.release() }
            wav.fill(0)
        }
    }

    private data class ParsedWav(
        val sampleRate: Int,
        val channels: Int,
        val bitsPerSample: Int,
        val dataOffset: Int,
        val dataLength: Int,
    )

    private fun parsePcmWav(wav: ByteArray): ParsedWav? {
        if (wav.size < 44) return null
        if (wav[0] != 'R'.code.toByte() || wav[1] != 'I'.code.toByte() ||
            wav[2] != 'F'.code.toByte() || wav[3] != 'F'.code.toByte()
        ) return null
        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var channels = 1
        var sampleRate = 24000
        var bitsPerSample = 16
        while (pos + 8 <= wav.size) {
            val id = String(wav, pos, 4, Charsets.US_ASCII)
            val size = buf.getInt(pos + 4).coerceAtLeast(0)
            val payloadStart = pos + 8
            when (id) {
                "fmt " -> if (payloadStart + 16 <= wav.size) {
                    channels = buf.getShort(payloadStart + 2).toInt().coerceAtLeast(1)
                    sampleRate = buf.getInt(payloadStart + 4).coerceIn(8000, 48000)
                    bitsPerSample = buf.getShort(payloadStart + 14).toInt()
                }
                "data" -> return ParsedWav(
                    sampleRate = sampleRate,
                    channels = channels,
                    bitsPerSample = bitsPerSample,
                    dataOffset = payloadStart,
                    dataLength = size.coerceAtMost(wav.size - payloadStart),
                )
            }
            pos = payloadStart + size + (size and 1)
        }
        return null
    }
}
