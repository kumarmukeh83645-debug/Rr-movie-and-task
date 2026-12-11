package com.example.audio

import android.content.Context
import com.example.data.model.SfxType
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Zero-Gemini-Quota Sound Effects Synthesizer & Local Natural SFX Cache.
 *
 * - Reels SFX (whoosh, pop, bass_drop, heartbeat, drumroll, alert_beep, countdown):
 *   Synthesized locally with studio envelopes & filters, cached to filesDir/sfx_cache.
 * - Natural SFX (applause, rain, crowd):
 *   Generated once via procedural acoustic sound engine & permanently cached in filesDir/sfx_cache
 *   so every subsequent use costs 0 API & instant playback/mixing.
 */
class SfxSoundEngine(context: Context) {
    private val cacheDir = File(context.applicationContext.filesDir, "sfx_cache").apply {
        if (!exists()) mkdirs()
    }

    fun getOrCreateSfxSamples(type: SfxType, targetSampleRate: Int = 24000): FloatArray {
        val wavFile = File(cacheDir, "${type.key}_${targetSampleRate}.wav")
        if (wavFile.exists() && wavFile.length() > 44L) {
            val parsed = StudioAudioProcessor.parseWav(wavFile.readBytes())
            if (parsed.pcmBytes.size >= 4) {
                return pcm16BytesToFloats(parsed.pcmBytes)
            }
        }

        val samples = when (type) {
            SfxType.WHOOSH -> synthWhoosh(targetSampleRate)
            SfxType.POP -> synthPop(targetSampleRate)
            SfxType.BASS_DROP -> synthBassDrop(targetSampleRate)
            SfxType.HEARTBEAT -> synthHeartbeat(targetSampleRate)
            SfxType.DRUMROLL -> synthDrumroll(targetSampleRate)
            SfxType.ALERT_BEEP -> synthAlertBeep(targetSampleRate)
            SfxType.COUNTDOWN -> synthCountdown(targetSampleRate)
            SfxType.APPLAUSE -> synthNaturalApplause(targetSampleRate)
            SfxType.RAIN -> synthNaturalRain(targetSampleRate)
            SfxType.CROWD -> synthNaturalCrowd(targetSampleRate)
        }

        applyFadeInOut(samples, fadeInMs = 35, fadeOutMs = 60, sampleRate = targetSampleRate)
        val wavBytes = floatsToWavBytes(samples, targetSampleRate)
        wavFile.writeBytes(wavBytes)
        return samples
    }

    fun getOrCreateSfxWavFile(type: SfxType, targetSampleRate: Int = 24000): File {
        getOrCreateSfxSamples(type, targetSampleRate)
        return File(cacheDir, "${type.key}_${targetSampleRate}.wav")
    }

    private fun synthWhoosh(sr: Int): FloatArray {
        val n = (sr * 0.55f).toInt()
        val out = FloatArray(n)
        val rng = Random(101)
        var lp1 = 0f
        var lp2 = 0f
        var hpState = 0f
        var prevIn = 0f
        for (i in 0 until n) {
            val t = i.toFloat() / n
            val env = sin(PI * t).toFloat().let { it * it }
            val white = rng.nextFloat() * 2f - 1f
            // Sweeping low-pass + high-pass bell
            val cutoff = 280f + 2300f * sin(PI * t).toFloat()
            val alpha = (2.0 * PI * cutoff / sr).toFloat().coerceIn(0.02f, 0.75f)
            lp1 += alpha * (white - lp1)
            lp2 += alpha * (lp1 - lp2)
            hpState = 0.94f * (hpState + lp2 - prevIn)
            prevIn = lp2
            out[i] = (hpState * env * 1.45f).coerceIn(-0.9f, 0.9f)
        }
        return out
    }

    private fun synthPop(sr: Int): FloatArray {
        val n = (sr * 0.14f).toInt()
        val out = FloatArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val sec = i.toDouble() / sr
            val freq = 860.0 * exp(-sec * 36.0) + 140.0
            phase += 2.0 * PI * freq / sr
            val env = exp(-sec * 32.0).toFloat() * (i.toFloat() / (sr * 0.004f)).coerceAtMost(1f)
            out[i] = (sin(phase).toFloat() * env * 0.85f)
        }
        return out
    }

    private fun synthBassDrop(sr: Int): FloatArray {
        val n = (sr * 1.15f).toInt()
        val out = FloatArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val sec = i.toDouble() / sr
            val freq = 36.0 + 108.0 * exp(-sec * 5.8)
            phase += 2.0 * PI * freq / sr
            val punch = if (sec < 0.03) (1.0 - sec / 0.03).toFloat() * 0.35f * sin(2.0 * PI * 180.0 * sec).toFloat() else 0f
            val env = (i.toFloat() / (sr * 0.008f)).coerceAtMost(1f) * exp(-sec * 2.25).toFloat()
            val body = tanh((sin(phase) * 1.35)).toFloat() * env
            out[i] = (body * 0.85f + punch).coerceIn(-0.95f, 0.95f)
        }
        return out
    }

    private fun synthHeartbeat(sr: Int): FloatArray {
        val n = (sr * 1.30f).toInt()
        val out = FloatArray(n)
        val beatTimes = listOf(0.04f, 0.23f, 0.72f, 0.91f)
        val beatGains = listOf(0.85f, 0.58f, 0.85f, 0.55f)
        beatTimes.forEachIndexed { idx, startSec ->
            val startIdx = (startSec * sr).toInt()
            val len = (0.16f * sr).toInt()
            var phase = 0.0
            for (j in 0 until len) {
                val pos = startIdx + j
                if (pos >= n) break
                val t = j.toDouble() / sr
                val freq = 58.0 * exp(-t * 14.0) + 28.0
                phase += 2.0 * PI * freq / sr
                val env = (j.toFloat() / (sr * 0.006f)).coerceAtMost(1f) * exp(-t * 20.0).toFloat()
                out[pos] += sin(phase).toFloat() * env * beatGains[idx]
            }
        }
        return out
    }

    private fun synthDrumroll(sr: Int): FloatArray {
        val n = (sr * 1.35f).toInt()
        val out = FloatArray(n)
        val rng = Random(303)
        // Accelerating snare hits from t=0.0 to t=1.25
        var t = 0.02f
        var step = 0.095f
        while (t < 1.22f) {
            val start = (t * sr).toInt()
            val hitLen = (0.075f * sr).toInt()
            val progress = (t / 1.25f).coerceIn(0.25f, 1.0f)
            var lp = 0f
            for (j in 0 until hitLen) {
                val idx = start + j
                if (idx >= n) break
                val sec = j.toFloat() / sr
                val env = exp(-sec * 42f)
                val body = sin(2.0 * PI * 185.0 * sec).toFloat() * 0.35f
                val noise = rng.nextFloat() * 2f - 1f
                lp += 0.35f * (noise - lp)
                val snare = (noise - lp) * 0.7f
                out[idx] += (body + snare) * env * progress * 0.65f
            }
            t += step
            step = (step * 0.88f).coerceAtLeast(0.036f)
        }
        // Final crash accent at 1.22s
        val crashStart = (1.20f * sr).toInt()
        for (j in 0 until (n - crashStart)) {
            val sec = j.toFloat() / sr
            val env = exp(-sec * 9f)
            val noise = rng.nextFloat() * 2f - 1f
            out[crashStart + j] += noise * env * 0.45f
        }
        for (i in out.indices) {
            out[i] = out[i].coerceIn(-0.92f, 0.92f)
        }
        return out
    }

    private fun synthAlertBeep(sr: Int): FloatArray {
        val n = (sr * 0.36f).toInt()
        val out = FloatArray(n)
        for (i in 0 until n) {
            val sec = i.toDouble() / sr
            val env = (i.toFloat() / (sr * 0.008f)).coerceAtMost(1f) * exp(-sec * 11.0).toFloat()
            val tone1 = sin(2.0 * PI * 880.0 * sec).toFloat()
            val tone2 = sin(2.0 * PI * 1320.0 * sec).toFloat() * 0.45f
            out[i] = (tone1 + tone2) * env * 0.48f
        }
        return out
    }

    private fun synthCountdown(sr: Int): FloatArray {
        val n = (sr * 1.25f).toInt()
        val out = FloatArray(n)
        val pips = listOf(0.04f to 980.0, 0.44f to 980.0, 0.84f to 1480.0)
        pips.forEachIndexed { idx, (startSec, freq) ->
            val startIdx = (startSec * sr).toInt()
            val len = ((if (idx == 2) 0.32f else 0.18f) * sr).toInt()
            for (j in 0 until len) {
                val pos = startIdx + j
                if (pos >= n) break
                val sec = j.toDouble() / sr
                val env = (j.toFloat() / (sr * 0.006f)).coerceAtMost(1f) * exp(-sec * (if (idx == 2) 7.5 else 14.0)).toFloat()
                out[pos] += sin(2.0 * PI * freq * sec).toFloat() * env * 0.55f
            }
        }
        return out
    }

    private fun synthNaturalApplause(sr: Int): FloatArray {
        val n = (sr * 1.85f).toInt()
        val out = FloatArray(n)
        val rng = Random(707)
        // Generate ~150 staggered audience hand claps across the 1.85s span
        repeat(150) {
            val centerSec = rng.nextFloat() * 1.55f + 0.04f
            val startIdx = (centerSec * sr).toInt()
            val clapLen = (0.045f * sr).toInt()
            val pitchBand = 0.22f + rng.nextFloat() * 0.35f
            val amp = 0.16f + rng.nextFloat() * 0.22f
            var lp = 0f
            var hp = 0f
            var prev = 0f
            for (j in 0 until clapLen) {
                val pos = startIdx + j
                if (pos >= n) break
                val sec = j.toFloat() / sr
                val env = exp(-sec * 72f)
                val white = rng.nextFloat() * 2f - 1f
                lp += pitchBand * (white - lp)
                hp = 0.86f * (hp + lp - prev)
                prev = lp
                out[pos] += hp * env * amp
            }
        }
        // Global crowd swell envelope + soft limiting
        for (i in 0 until n) {
            val t = i.toFloat() / n
            val swell = sin(PI * t).toFloat().coerceAtLeast(0f)
            out[i] = tanh((out[i] * (0.45f + 0.65f * swell)).toDouble()).toFloat() * 0.78f
        }
        return out
    }

    private fun synthNaturalRain(sr: Int): FloatArray {
        val n = (sr * 2.0f).toInt()
        val out = FloatArray(n)
        val rng = Random(909)
        // Pink-ish noise rain bed (Paul Kellet 3-stage approximation)
        var b0 = 0f
        var b1 = 0f
        var b2 = 0f
        for (i in 0 until n) {
            val white = rng.nextFloat() * 2f - 1f
            b0 = 0.99765f * b0 + white * 0.0990460f
            b1 = 0.96300f * b1 + white * 0.2965164f
            b2 = 0.57000f * b2 + white * 1.0526913f
            val pink = (b0 + b1 + b2 + white * 0.1848f) * 0.11f
            out[i] = pink
        }
        // Add subtle distinct raindrop splashes
        repeat(90) {
            val start = rng.nextInt(n - (sr * 0.05f).toInt())
            val dropFreq = 1100.0 + rng.nextDouble() * 2100.0
            val len = (0.025f * sr).toInt()
            val gain = 0.08f + rng.nextFloat() * 0.12f
            for (j in 0 until len) {
                val sec = j.toDouble() / sr
                val env = exp(-sec * 160.0).toFloat()
                out[start + j] += sin(2.0 * PI * dropFreq * sec).toFloat() * env * gain
            }
        }
        for (i in 0 until n) {
            out[i] = out[i].coerceIn(-0.85f, 0.85f)
        }
        return out
    }

    private fun synthNaturalCrowd(sr: Int): FloatArray {
        val n = (sr * 1.9f).toInt()
        val out = FloatArray(n)
        val rng = Random(505)
        var lp1 = 0f
        var lp2 = 0f
        var hp = 0f
        var prev = 0f
        for (i in 0 until n) {
            val sec = i.toDouble() / sr
            val white = rng.nextFloat() * 2f - 1f
            // Warm mid-band ambient murmur (350Hz - 1400Hz) with slow organic modulation
            lp1 += 0.26f * (white - lp1)
            lp2 += 0.22f * (lp1 - lp2)
            hp = 0.91f * (hp + lp2 - prev)
            prev = lp2
            val mod = 0.72f + 0.28f * sin(2.0 * PI * 1.7 * sec).toFloat() * sin(2.0 * PI * 0.6 * sec).toFloat()
            out[i] = (hp * mod * 0.85f).coerceIn(-0.8f, 0.8f)
        }
        return out
    }

    private fun applyFadeInOut(samples: FloatArray, fadeInMs: Int, fadeOutMs: Int, sampleRate: Int) {
        val fadeInSamples = ((fadeInMs / 1000f) * sampleRate).toInt().coerceAtMost(samples.size / 3)
        val fadeOutSamples = ((fadeOutMs / 1000f) * sampleRate).toInt().coerceAtMost(samples.size / 3)
        for (i in 0 until fadeInSamples) {
            val g = i.toFloat() / fadeInSamples.coerceAtLeast(1)
            samples[i] *= g
        }
        for (i in 0 until fadeOutSamples) {
            val idx = samples.size - 1 - i
            val g = i.toFloat() / fadeOutSamples.coerceAtLeast(1)
            samples[idx] *= g
        }
    }

    private fun pcm16BytesToFloats(pcmBytes: ByteArray): FloatArray {
        val count = pcmBytes.size / 2
        val out = FloatArray(count)
        val buf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) {
            out[i] = buf.getShort(i * 2) / 32768f
        }
        return out
    }

    private fun floatsToWavBytes(samples: FloatArray, sampleRate: Int): ByteArray {
        val pcmBytes = ByteArray(samples.size * 2)
        val buf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in samples.indices) {
            val s = (samples[i].coerceIn(-0.99f, 0.99f) * 32767f).toInt().toShort()
            buf.putShort(i * 2, s)
        }
        return StudioAudioProcessor.buildWavBytes(pcmBytes, sampleRate = sampleRate, channels = 1, bitsPerSample = 16)
    }
}
