package app.showhow.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.sqrt

/**
 * In-memory 16-bit mono PCM audio buffer. Never written to disk.
 */
class PcmAudio(
    val samples: ShortArray,
    val sampleRateHz: Int = 16_000,
) : AutoCloseable {
    val durationSec: Float
        get() = if (sampleRateHz <= 0) 0f else samples.size.toFloat() / sampleRateHz.toFloat()

    /** Overwrites samples in memory once transcription finishes or fails. */
    fun clear() {
        samples.fill(0)
    }

    override fun close() = clear()
}

object PcmWav {
    const val SAMPLE_RATE_HZ = 16_000
    const val CHANNELS = 1
    const val BITS_PER_SAMPLE = 16
    const val HEADER_BYTES = 44

    /** Encodes 16-bit mono PCM into a standard 44-byte RIFF/WAVE byte array in memory. */
    fun encode(audio: PcmAudio): ByteArray {
        val sampleRate = audio.sampleRateHz
        val dataSize = audio.samples.size * 2
        val byteRate = sampleRate * CHANNELS * (BITS_PER_SAMPLE / 8)
        val blockAlign = (CHANNELS * (BITS_PER_SAMPLE / 8)).toShort()

        val buf = ByteBuffer.allocate(HEADER_BYTES + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        // RIFF chunk descriptor
        buf.put('R'.code.toByte())
        buf.put('I'.code.toByte())
        buf.put('F'.code.toByte())
        buf.put('F'.code.toByte())
        buf.putInt(36 + dataSize)
        buf.put('W'.code.toByte())
        buf.put('A'.code.toByte())
        buf.put('V'.code.toByte())
        buf.put('E'.code.toByte())
        // fmt sub-chunk
        buf.put('f'.code.toByte())
        buf.put('m'.code.toByte())
        buf.put('t'.code.toByte())
        buf.put(' '.code.toByte())
        buf.putInt(16) // PCM sub-chunk size
        buf.putShort(1) // AudioFormat = 1 (PCM)
        buf.putShort(CHANNELS.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate)
        buf.putShort(blockAlign)
        buf.putShort(BITS_PER_SAMPLE.toShort())
        // data sub-chunk
        buf.put('d'.code.toByte())
        buf.put('a'.code.toByte())
        buf.put('t'.code.toByte())
        buf.put('a'.code.toByte())
        buf.putInt(dataSize)
        for (s in audio.samples) {
            buf.putShort(s)
        }
        return buf.array()
    }

    /** Computes normalized RMS amplitude in [0.0, 1.0] for a PCM frame. */
    fun rms(samples: ShortArray, count: Int = samples.size): Float {
        if (count <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until count) {
            val v = samples[i].toDouble() / 32768.0
            sumSq += v * v
        }
        return sqrt(sumSq / count).toFloat()
    }
}

enum class VadDecision {
    CONTINUE,
    STOP_SILENCE,
    STOP_MAX_DURATION,
    STOP_NO_SPEECH,
}

/**
 * Pure-Kotlin energy-based silence detector with adaptive ambient noise-floor calibration
 * (handles TV/fan background noise without stalling to the 10 s cap).
 */
class SilenceDetector(
    private val sampleRateHz: Int = PcmWav.SAMPLE_RATE_HZ,
    private val silenceAfterSpeechMs: Long = 1_200L,
    private val maxDurationMs: Long = 10_000L,
    private val noSpeechTimeoutMs: Long = 5_000L,
    private val calibrationMs: Long = 240L,
    private val minSpeechRms: Float = 0.025f,
    private val noiseMultiplier: Float = 2.4f,
) {
    var heardSpeech: Boolean = false
        private set
    var totalMs: Long = 0L
        private set
    var silenceMs: Long = 0L
        private set

    private var calibratedMs: Long = 0L
    private var noiseSum: Float = 0f
    private var noiseFrames: Int = 0
    private var noiseFloorRms: Float = 0.008f

    val speechThresholdRms: Float
        get() = max(minSpeechRms, noiseFloorRms * noiseMultiplier)

    fun feed(frame: ShortArray, count: Int = frame.size): VadDecision {
        if (count <= 0) return VadDecision.CONTINUE
        val frameMs = (count * 1_000L) / sampleRateHz
        val energy = PcmWav.rms(frame, count)
        totalMs += frameMs

        // Calibrate ambient noise floor on the opening frames unless immediate loud speech starts.
        if (calibratedMs < calibrationMs && !heardSpeech && energy < minSpeechRms * 2.5f) {
            calibratedMs += frameMs
            noiseSum += energy
            noiseFrames += 1
            noiseFloorRms = (noiseSum / noiseFrames).coerceIn(0.002f, 0.12f)
        }

        if (energy >= speechThresholdRms) {
            heardSpeech = true
            silenceMs = 0L
        } else if (heardSpeech) {
            silenceMs += frameMs
            if (silenceMs >= silenceAfterSpeechMs) {
                return VadDecision.STOP_SILENCE
            }
        } else {
            // Gently adapt noise floor downward if room gets quieter.
            if (energy < noiseFloorRms) {
                noiseFloorRms = (noiseFloorRms * 0.9f + energy * 0.1f).coerceAtLeast(0.002f)
            }
            if (noSpeechTimeoutMs > 0 && totalMs >= noSpeechTimeoutMs) {
                return VadDecision.STOP_NO_SPEECH
            }
        }

        if (totalMs >= maxDurationMs) {
            return VadDecision.STOP_MAX_DURATION
        }
        return VadDecision.CONTINUE
    }
}

/**
 * Pure-Kotlin barge-in detector for live call mode: requires sustained speech energy
 * above the ambient floor for [requiredMs] so brief taps/clicks never interrupt TTS.
 */
class BargeInDetector(
    private val sampleRateHz: Int = PcmWav.SAMPLE_RATE_HZ,
    private val requiredMs: Long = 220L,
    private val minBargeInRms: Float = 0.045f,
    private val noiseMultiplier: Float = 3.0f,
) {
    private var sustainedMs: Long = 0L

    fun reset() {
        sustainedMs = 0L
    }

    fun feed(frame: ShortArray, count: Int, noiseFloorRms: Float): Boolean {
        if (count <= 0) return false
        val frameMs = (count * 1_000L) / sampleRateHz
        val threshold = max(minBargeInRms, noiseFloorRms * noiseMultiplier)
        val energy = PcmWav.rms(frame, count)
        if (energy >= threshold) {
            sustainedMs += frameMs
            if (sustainedMs >= requiredMs) {
                sustainedMs = 0L
                return true
            }
        } else {
            sustainedMs = 0L
        }
        return false
    }
}
