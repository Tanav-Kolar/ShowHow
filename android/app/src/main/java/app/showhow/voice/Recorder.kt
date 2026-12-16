package app.showhow.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * In-memory single-shot microphone recorder.
 * Audio is held in RAM only, never written to disk, and zeroed on release.
 */
class Recorder(
    private val sampleRateHz: Int = PcmWav.SAMPLE_RATE_HZ,
) {
    private val stopRequested = AtomicBoolean(false)

    fun requestStop() {
        stopRequested.set(true)
    }

    @SuppressLint("MissingPermission")
    suspend fun recordUtterance(
        onLevel: ((Float) -> Unit)? = null,
    ): PcmAudio? = withContext(Dispatchers.IO) {
        stopRequested.set(false)
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) return@withContext null

        val frameSamples = sampleRateHz / 25 // 40 ms frames = 640 samples
        val bufferBytes = max(minBuf, frameSamples * 2 * 4)
        val record = createAudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, bufferBytes)
            ?: return@withContext null

        val aec = attachAec(record.audioSessionId)
        val ns = attachNoiseSuppressor(record.audioSessionId)
        val detector = SilenceDetector(sampleRateHz = sampleRateHz)
        val maxSamples = sampleRateHz * 10 // 10 s cap
        val pcm = ShortArray(maxSamples)
        var written = 0
        val frame = ShortArray(frameSamples)

        try {
            record.startRecording()
            while (currentCoroutineContext().isActive && !stopRequested.get() && written < maxSamples) {
                val toRead = minOf(frame.size, maxSamples - written)
                val n = record.read(frame, 0, toRead)
                if (n <= 0) break
                System.arraycopy(frame, 0, pcm, written, n)
                written += n
                onLevel?.invoke(PcmWav.rms(frame, n))
                if (detector.feed(frame, n) != VadDecision.CONTINUE) {
                    break
                }
            }
            if (!detector.heardSpeech && !stopRequested.get()) {
                return@withContext null
            }
            if (written < sampleRateHz / 5) { // < 200 ms
                return@withContext null
            }
            PcmAudio(pcm.copyOf(written), sampleRateHz)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        } finally {
            pcm.fill(0)
            frame.fill(0)
            runCatching { record.stop() }
            runCatching { record.release() }
            runCatching { aec?.release() }
            runCatching { ns?.release() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(source: Int, bufferBytes: Int): AudioRecord? {
        return try {
            val r = AudioRecord(
                source,
                sampleRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
            if (r.state == AudioRecord.STATE_INITIALIZED) r else {
                r.release()
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Live call-mode microphone loop (Boloma-style companion experience).
 *
 * Runs ONLY while a guided session is explicitly active and unmuted, and pauses automatically
 * on blocked/private screens. Uses VOICE_COMMUNICATION + hardware AcousticEchoCanceler so the
 * user can barge in naturally while Showhow is speaking without Showhow hearing itself.
 *
 * Audio stays strictly in RAM and is overwritten after each utterance.
 */
class CallMicLoop(
    private val sampleRateHz: Int = PcmWav.SAMPLE_RATE_HZ,
    private val isAssistantSpeaking: () -> Boolean,
    private val onBargeIn: () -> Unit,
    private val onUtterance: (PcmAudio) -> Unit,
) {
    private val running = AtomicBoolean(false)
    @Volatile
    private var paused: Boolean = false
    @Volatile
    private var worker: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        paused = false
        val t = Thread(::loop, "ShowhowCallMic").apply { isDaemon = true }
        worker = t
        t.start()
    }

    fun setPaused(shouldPause: Boolean) {
        paused = shouldPause
    }

    fun stop() {
        running.set(false)
        worker?.interrupt()
        worker = null
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        val frameSamples = sampleRateHz / 25 // 40 ms
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            running.set(false)
            return
        }
        val bufferBytes = max(minBuf, frameSamples * 2 * 4)

        while (running.get()) {
            if (paused) {
                try {
                    Thread.sleep(150L)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }

            val record = try {
                val r = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRateHz,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes,
                )
                if (r.state == AudioRecord.STATE_INITIALIZED) r else {
                    r.release()
                    null
                }
            } catch (_: Exception) {
                null
            } ?: break

            val aec = attachAec(record.audioSessionId)
            val ns = attachNoiseSuppressor(record.audioSessionId)
            val frame = ShortArray(frameSamples)
            // Keep a ~320 ms rolling pre-roll so the first syllable of a barge-in isn't clipped.
            val preRollFrames = 8
            val preRoll = ArrayDeque<ShortArray>(preRollFrames)
            val maxSamples = sampleRateHz * 10
            val captureBuf = ShortArray(maxSamples)
            var captureLen = 0
            var capturing = false
            var silenceMs = 0L
            var noiseFloor = 0.01f
            val bargeIn = BargeInDetector(sampleRateHz = sampleRateHz)

            try {
                record.startRecording()
                while (running.get() && !paused) {
                    val n = record.read(frame, 0, frame.size)
                    if (n <= 0) break
                    val frameMs = (n * 1_000L) / sampleRateHz
                    val energy = PcmWav.rms(frame, n)
                    val speaking = isAssistantSpeaking()

                    if (!capturing) {
                        if (preRoll.size >= preRollFrames) preRoll.removeFirst()
                        preRoll.addLast(frame.copyOf(n))

                        if (speaking) {
                            // Barge-in detection while Showhow is speaking.
                            if (bargeIn.feed(frame, n, noiseFloor)) {
                                onBargeIn()
                                capturing = true
                                captureLen = 0
                                silenceMs = 0L
                                for (p in preRoll) {
                                    val copyLen = minOf(p.size, maxSamples - captureLen)
                                    if (copyLen > 0) {
                                        System.arraycopy(p, 0, captureBuf, captureLen, copyLen)
                                        captureLen += copyLen
                                    }
                                }
                                preRoll.clear()
                            }
                        } else {
                            bargeIn.reset()
                            val threshold = max(0.025f, noiseFloor * 2.4f)
                            if (energy >= threshold) {
                                capturing = true
                                captureLen = 0
                                silenceMs = 0L
                                for (p in preRoll) {
                                    val copyLen = minOf(p.size, maxSamples - captureLen)
                                    if (copyLen > 0) {
                                        System.arraycopy(p, 0, captureBuf, captureLen, copyLen)
                                        captureLen += copyLen
                                    }
                                }
                                preRoll.clear()
                            } else {
                                // Smoothly track ambient noise floor while idle.
                                noiseFloor = (noiseFloor * 0.94f + energy * 0.06f).coerceIn(0.003f, 0.12f)
                            }
                        }
                    } else {
                        val copyLen = minOf(n, maxSamples - captureLen)
                        if (copyLen > 0) {
                            System.arraycopy(frame, 0, captureBuf, captureLen, copyLen)
                            captureLen += copyLen
                        }
                        val threshold = max(0.022f, noiseFloor * 2.2f)
                        if (energy >= threshold) {
                            silenceMs = 0L
                        } else {
                            silenceMs += frameMs
                        }
                        if (silenceMs >= 1_200L || captureLen >= maxSamples) {
                            if (captureLen >= sampleRateHz / 4) { // >= 250 ms
                                onUtterance(PcmAudio(captureBuf.copyOf(captureLen), sampleRateHz))
                            }
                            captureBuf.fill(0)
                            captureLen = 0
                            capturing = false
                            silenceMs = 0L
                            bargeIn.reset()
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                captureBuf.fill(0)
                frame.fill(0)
                preRoll.forEach { it.fill(0) }
                preRoll.clear()
                runCatching { record.stop() }
                runCatching { record.release() }
                runCatching { aec?.release() }
                runCatching { ns?.release() }
            }
        }
        running.set(false)
    }
}

private fun attachAec(audioSessionId: Int): AcousticEchoCanceler? {
    return try {
        if (AcousticEchoCanceler.isAvailable()) {
            AcousticEchoCanceler.create(audioSessionId)?.apply { enabled = true }
        } else {
            null
        }
    } catch (_: Exception) {
        null
    }
}

private fun attachNoiseSuppressor(audioSessionId: Int): NoiseSuppressor? {
    return try {
        if (NoiseSuppressor.isAvailable()) {
            NoiseSuppressor.create(audioSessionId)?.apply { enabled = true }
        } else {
            null
        }
    } catch (_: Exception) {
        null
    }
}
