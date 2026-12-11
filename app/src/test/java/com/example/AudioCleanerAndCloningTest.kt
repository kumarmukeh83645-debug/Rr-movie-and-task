package com.example

import com.example.audio.StudioAudioProcessor
import com.example.audio.VoiceQualityStatus
import com.example.audio.VoiceSampleQualityAnalyzer
import com.example.data.remote.HuggingFaceGradioClient
import com.example.data.remote.SecretKeyParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class AudioCleanerAndCloningTest {

    @Test
    fun sampleQualityAnalyzerFlagsTooShortTooQuietClippingAndGood() {
        val sr = 24000

        // 3s -> TOO_SHORT
        val shortSamples = FloatArray(sr * 3) { i -> 0.25f * sin(2.0 * PI * 220.0 * i / sr).toFloat() }
        assertEquals(VoiceQualityStatus.TOO_SHORT, VoiceSampleQualityAnalyzer.analyzePcmQuality(shortSamples, sr).status)

        // 8s very quiet -> TOO_QUIET
        val quietSamples = FloatArray(sr * 8) { i -> 0.004f * sin(2.0 * PI * 220.0 * i / sr).toFloat() }
        assertEquals(VoiceQualityStatus.TOO_QUIET, VoiceSampleQualityAnalyzer.analyzePcmQuality(quietSamples, sr).status)

        // 8s heavy clipping -> CLIPPING
        val clippedSamples = FloatArray(sr * 8) { i -> if (i % 4 < 2) 0.995f else -0.995f }
        assertEquals(VoiceQualityStatus.CLIPPING, VoiceSampleQualityAnalyzer.analyzePcmQuality(clippedSamples, sr).status)

        // 10s healthy level -> GOOD
        val goodSamples = FloatArray(sr * 10) { i -> 0.22f * sin(2.0 * PI * 210.0 * i / sr).toFloat() }
        val goodReport = VoiceSampleQualityAnalyzer.analyzePcmQuality(goodSamples, sr)
        assertEquals(VoiceQualityStatus.GOOD, goodReport.status)
        assertTrue(goodReport.durationSec >= 9.9f)
    }

    @Test
    fun cleanVoiceAudioReducesQuietHissWhilePreservingVocalPresence() {
        val sr = 24000
        // 1.5s quiet background hiss + rumble followed by 1.5s clear 300 Hz speech tone
        val samples = FloatArray(sr * 3) { i ->
            val rumble = 0.015f * sin(2.0 * PI * 30.0 * i / sr).toFloat()
            val hiss = if (i % 2 == 0) 0.006f else -0.006f
            val voice = if (i >= sr * 3 / 2) 0.22f * sin(2.0 * PI * 320.0 * i / sr).toFloat() else 0f
            rumble + hiss + voice
        }
        val rawWav = StudioAudioProcessor.floatsToWavBytes(samples, sr)
        val (cleanedWav, durationMs) = StudioAudioProcessor.cleanVoiceAudio(
            rawWavBytes = rawWav,
            noiseReductionStrength = 0.85f,
            bassGainDb = 2.0f,
            clarityGainDb = 3.0f,
            compressorStrength = 0.6f,
        )

        assertTrue(durationMs in 2900L..3100L)
        val cleanedFloats = StudioAudioProcessor.pcm16ToFloats(StudioAudioProcessor.parseWav(cleanedWav).pcmBytes)

        fun rmsRange(arr: FloatArray, from: Int, to: Int): Float {
            var sum = 0.0
            for (k in from until to) {
                sum += arr[k] * arr[k]
            }
            return sqrt(sum / (to - from)).toFloat()
        }

        val noiseSegmentRms = rmsRange(cleanedFloats, sr / 4, sr)
        val speechSegmentRms = rmsRange(cleanedFloats, sr * 2, sr * 2 + sr / 2)
        // Speech segment must strongly dominate quiet noise segment after cleaning
        assertTrue("Expected speech RMS ($speechSegmentRms) > 5x cleaned noise RMS ($noiseSegmentRms)", speechSegmentRms > noiseSegmentRms * 5f)
    }

    @Test
    fun autoDuckingLowersBackgroundMusicDuringVoiceSpeech() {
        val sr = 24000
        // 3s voice: silent 0..1s, loud speech 1..2s, silent 2..3s
        val voiceSamples = FloatArray(sr * 3) { i ->
            if (i in sr until (sr * 2)) 0.32f * sin(2.0 * PI * 240.0 * i / sr).toFloat() else 0f
        }
        // Constant 0.5 amplitude 440Hz music bed
        val musicSamples = FloatArray(sr * 3) { i ->
            0.50f * sin(2.0 * PI * 440.0 * i / sr).toFloat()
        }

        val voiceWav = StudioAudioProcessor.floatsToWavBytes(voiceSamples, sr)
        val musicWav = StudioAudioProcessor.floatsToWavBytes(musicSamples, sr)

        val (duckedWav, _) = StudioAudioProcessor.mixVoiceWithMusicAutoDuck(
            voiceWavBytes = voiceWav,
            musicWavBytes = musicWav,
            musicBaseVolume = 0.5f,
            autoDuckingEnabled = true,
            duckDepth = 0.80f,
        )
        val (unduckedWav, _) = StudioAudioProcessor.mixVoiceWithMusicAutoDuck(
            voiceWavBytes = voiceWav,
            musicWavBytes = musicWav,
            musicBaseVolume = 0.5f,
            autoDuckingEnabled = false,
            duckDepth = 0.80f,
        )

        val duckedFloats = StudioAudioProcessor.pcm16ToFloats(StudioAudioProcessor.parseWav(duckedWav).pcmBytes)
        val unduckedFloats = StudioAudioProcessor.pcm16ToFloats(StudioAudioProcessor.parseWav(unduckedWav).pcmBytes)

        // Subtract known voice signal during 1.2s..1.8s to isolate music level inside the active voice region
        fun residualMusicRms(mixed: FloatArray, startIdx: Int, endIdx: Int): Float {
            var sum = 0.0
            for (k in startIdx until endIdx) {
                val musicOnly = mixed[k] - voiceSamples[k]
                sum += musicOnly * musicOnly
            }
            return sqrt(sum / (endIdx - startIdx)).toFloat()
        }

        val duckedMusicInSpeech = residualMusicRms(duckedFloats, (sr * 1.25f).toInt(), (sr * 1.85f).toInt())
        val unduckedMusicInSpeech = residualMusicRms(unduckedFloats, (sr * 1.25f).toInt(), (sr * 1.85f).toInt())

        assertTrue(
            "Expected ducked music RMS ($duckedMusicInSpeech) < 50% of unducked ($unduckedMusicInSpeech)",
            duckedMusicInSpeech < unduckedMusicInSpeech * 0.5f,
        )
    }

    @Test
    fun huggingFaceSpaceUrlResolverHandlesSlugsHubUrlsAndDirectSubdomains() {
        assertEquals(
            "https://resembleai-chatterbox-multilingual-tts.hf.space",
            HuggingFaceGradioClient.resolveSpaceBaseUrl("ResembleAI/Chatterbox-Multilingual-TTS"),
        )
        assertEquals(
            "https://stabilityai-stable-audio-open-1-0.hf.space",
            HuggingFaceGradioClient.resolveSpaceBaseUrl("https://huggingface.co/spaces/stabilityai/stable-audio-open-1.0"),
        )
        assertEquals(
            "https://mrfakename-e2-f5-tts.hf.space",
            HuggingFaceGradioClient.resolveSpaceBaseUrl("https://mrfakename-e2-f5-tts.hf.space/gradio_api"),
        )
        assertNull(SecretKeyParser.normalizeSecretOrNull("MY_HF_TOKEN"))
    }
}
