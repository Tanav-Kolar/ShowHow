package app.showhow

import app.showhow.voice.BargeInDetector
import app.showhow.voice.MidSessionCommand
import app.showhow.voice.PcmAudio
import app.showhow.voice.PcmWav
import app.showhow.voice.ResilientStt
import app.showhow.voice.SilenceDetector
import app.showhow.voice.SpeakDeduper
import app.showhow.voice.SpeechToText
import app.showhow.voice.SttResult
import app.showhow.voice.VadDecision
import app.showhow.voice.VoiceCommands
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class VoiceTest {
    private fun toneFrame(sampleCount: Int, amplitude: Int, freqHz: Double = 440.0): ShortArray {
        return ShortArray(sampleCount) { i ->
            (sin(2.0 * PI * freqHz * i / PcmWav.SAMPLE_RATE_HZ) * amplitude).toInt().toShort()
        }
    }

    @Test
    fun silenceDetector_stopsAfterSpeechThenSilence() {
        val det = SilenceDetector()
        val frame = 640 // 40 ms at 16 kHz
        val quiet = ShortArray(frame) { 0 }
        val speech = toneFrame(frame, amplitude = 8_000)

        // 240 ms room calibration
        repeat(6) { assertEquals(VadDecision.CONTINUE, det.feed(quiet)) }
        // 800 ms speech
        repeat(20) { assertEquals(VadDecision.CONTINUE, det.feed(speech)) }
        assertTrue(det.heardSpeech)

        // 1.2 s silence -> STOP_SILENCE (30 frames of 40 ms)
        var decision = VadDecision.CONTINUE
        for (i in 1..35) {
            decision = det.feed(quiet)
            if (decision != VadDecision.CONTINUE) break
        }
        assertEquals(VadDecision.STOP_SILENCE, decision)
    }

    @Test
    fun silenceDetector_handlesBackgroundTvNoise() {
        val det = SilenceDetector()
        val frame = 640
        val tvBg = toneFrame(frame, amplitude = 1_200, freqHz = 220.0)
        val speech = toneFrame(frame, amplitude = 10_000, freqHz = 500.0)

        // Calibrate on steady TV background
        repeat(6) { assertEquals(VadDecision.CONTINUE, det.feed(tvBg)) }
        // User speaks louder than TV
        repeat(15) { assertEquals(VadDecision.CONTINUE, det.feed(speech)) }
        assertTrue(det.heardSpeech)

        // User stops speaking, TV keeps playing -> should still detect silence
        var decision = VadDecision.CONTINUE
        for (i in 1..35) {
            decision = det.feed(tvBg)
            if (decision != VadDecision.CONTINUE) break
        }
        assertEquals(VadDecision.STOP_SILENCE, decision)
    }

    @Test
    fun silenceDetector_stopsOnAllSilenceAndOn10sCap() {
        val frame = 640
        val quiet = ShortArray(frame) { 0 }
        val allSilence = SilenceDetector()
        var silentDecision = VadDecision.CONTINUE
        for (i in 1..150) {
            silentDecision = allSilence.feed(quiet)
            if (silentDecision != VadDecision.CONTINUE) break
        }
        assertEquals(VadDecision.STOP_NO_SPEECH, silentDecision)

        val speech = toneFrame(frame, amplitude = 9_000)
        val capDet = SilenceDetector()
        var capDecision = VadDecision.CONTINUE
        for (i in 1..260) {
            capDecision = capDet.feed(speech)
            if (capDecision != VadDecision.CONTINUE) break
        }
        assertEquals(VadDecision.STOP_MAX_DURATION, capDecision)
        assertTrue(capDet.totalMs >= 10_000L)
    }

    @Test
    fun bargeInDetector_ignoresBriefClicksAndTriggersOnSustainedSpeech() {
        val bargeIn = BargeInDetector()
        val frame = 640 // 40 ms
        val loud = toneFrame(frame, amplitude = 10_000)
        val quiet = ShortArray(frame)

        // Brief 80 ms tap noise should NOT barge in
        assertFalse(bargeIn.feed(loud, frame, noiseFloorRms = 0.01f))
        assertFalse(bargeIn.feed(loud, frame, noiseFloorRms = 0.01f))
        assertFalse(bargeIn.feed(quiet, frame, noiseFloorRms = 0.01f))

        // Sustained 240 ms speech SHOULD trigger barge-in
        var triggered = false
        repeat(6) {
            if (bargeIn.feed(loud, frame, noiseFloorRms = 0.01f)) triggered = true
        }
        assertTrue(triggered)
    }

    @Test
    fun wavHeader_isValid16kMonoPcm() {
        val samples = shortArrayOf(0, 1000, -1000, 32767, -32768)
        val wav = PcmWav.encode(PcmAudio(samples, 16_000))
        assertEquals(44 + samples.size * 2, wav.size)

        val bb = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals(36 + samples.size * 2, bb.getInt(4))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals(16, bb.getInt(16))
        assertEquals(1.toShort(), bb.getShort(20)) // PCM
        assertEquals(1.toShort(), bb.getShort(22)) // mono
        assertEquals(16_000, bb.getInt(24)) // sample rate
        assertEquals(32_000, bb.getInt(28)) // byte rate
        assertEquals(2.toShort(), bb.getShort(32)) // block align
        assertEquals(16.toShort(), bb.getShort(34)) // bits per sample
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        assertEquals(samples.size * 2, bb.getInt(40))
        assertEquals(1000.toShort(), bb.getShort(46))
        assertEquals((-1000).toShort(), bb.getShort(48))
    }

    @Test
    fun speakDeduper_speaksOnlyOnChange() {
        val deduper = SpeakDeduper()
        val hint1 = Hint(hi = "Display दबाएँ", en = "Tap Display")
        val scrollHint = Hint(hi = "नीचे स्क्रॉल करें", en = "Try scrolling down")

        assertTrue(deduper.shouldSpeak("show:step1", hint1))
        // Ring repositions on scroll -> same step + same hint -> silent
        assertFalse(deduper.shouldSpeak("show:step1", hint1))
        // Target clipped -> changes to scroll message -> speaks
        assertTrue(deduper.shouldSpeak("show_scroll:step1", scrollHint))
        // Target scrolled back into view -> speaks step hint again
        assertTrue(deduper.shouldSpeak("show:step1", hint1))
        // New step -> speaks
        assertTrue(deduper.shouldSpeak("show:step2", Hint("Text size दबाएँ", "Tap Text size")))
        // Reset allows re-speaking
        deduper.reset()
        assertTrue(deduper.shouldSpeak("show:step1", hint1))
    }

    @Test
    fun resilientStt_followsPrimaryThenFallbackOrder() = runTest {
        val calls = mutableListOf<String>()
        val audio = PcmAudio(ShortArray(1600), 16_000)

        val okPrimary = object : SpeechToText {
            override val id = "server:sarvam"
            override suspend fun transcribe(audio: PcmAudio, langHint: String?): SttResult {
                calls.add(id)
                return SttResult.Ok("font bada karna hai", "hi-IN", id, 250)
            }
        }
        val failingPrimary = object : SpeechToText {
            override val id = "server:sarvam"
            override suspend fun transcribe(audio: PcmAudio, langHint: String?): SttResult {
                calls.add(id)
                return SttResult.Error("timeout", id)
            }
        }
        val okFallback = object : SpeechToText {
            override val id = "ondevice:android"
            override suspend fun transcribe(audio: PcmAudio, langHint: String?): SttResult {
                calls.add(id)
                return SttResult.Ok("bigger text", "en-IN", id, 180)
            }
        }

        // Case 1: Primary succeeds -> fallback is NOT called
        val r1 = ResilientStt(okPrimary, okFallback).transcribe(audio)
        assertTrue(r1 is SttResult.Ok)
        assertEquals(listOf("server:sarvam"), calls)

        // Case 2: Primary times out -> falls back to on-device
        calls.clear()
        val r2 = ResilientStt(failingPrimary, okFallback).transcribe(audio)
        assertTrue(r2 is SttResult.Ok)
        assertEquals("ondevice:android", (r2 as SttResult.Ok).provider)
        assertEquals(listOf("server:sarvam", "ondevice:android"), calls)
    }

    @Test
    fun voiceCommands_classifiesStopRepeatAndUtterance() {
        assertEquals(MidSessionCommand.Stop, VoiceCommands.classify("Ruk jao!"))
        assertEquals(MidSessionCommand.Stop, VoiceCommands.classify("बंद करो"))
        assertEquals(MidSessionCommand.Repeat, VoiceCommands.classify("दोबारा सुनाइए"))
        assertEquals(MidSessionCommand.Repeat, VoiceCommands.classify("say it again"))
        assertEquals(
            MidSessionCommand.Utterance("wifi chalu karna hai"),
            VoiceCommands.classify("wifi chalu karna hai"),
        )
    }

    @Test
    fun voiceCommands_classifiesConsentReplies() {
        assertEquals(app.showhow.voice.ConsentReply.YES, VoiceCommands.classifyConsent("Yes, please!"))
        assertEquals(app.showhow.voice.ConsentReply.YES, VoiceCommands.classifyConsent("हाँ, दिखाइए"))
        assertEquals(app.showhow.voice.ConsentReply.YES, VoiceCommands.classifyConsent("haan karo"))
        assertEquals(app.showhow.voice.ConsentReply.NO, VoiceCommands.classifyConsent("नहीं, रहने दो"))
        assertEquals(app.showhow.voice.ConsentReply.NO, VoiceCommands.classifyConsent("no thanks"))
        assertEquals(
            app.showhow.voice.ConsentReply.OTHER,
            VoiceCommands.classifyConsent("internet toh chal raha hai koi aur tarika batao"),
        )
    }
}
