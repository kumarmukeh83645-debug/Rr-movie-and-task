package com.example.audio

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

data class ParsedWav(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val pcmBytes: ByteArray,
) {
    val durationMs: Long
        get() {
            val bytesPerSec = sampleRate * channels * (bitsPerSample / 8)
            return if (bytesPerSec <= 0) 0L else (pcmBytes.size.toLong() * 1000L) / bytesPerSec
        }
}

object StudioAudioProcessor {

    fun parseWav(wavBytes: ByteArray): ParsedWav {
        if (wavBytes.size < 44 ||
            wavBytes[0] != 'R'.code.toByte() ||
            wavBytes[1] != 'I'.code.toByte() ||
            wavBytes[2] != 'F'.code.toByte() ||
            wavBytes[3] != 'F'.code.toByte()
        ) {
            return ParsedWav(24000, 1, 16, wavBytes)
        }

        val buf = ByteBuffer.wrap(wavBytes).order(ByteOrder.LITTLE_ENDIAN)
        var sampleRate = 24000
        var channels = 1
        var bitsPerSample = 16
        var dataOffset = 44
        var dataSize = wavBytes.size - 44

        var pos = 12
        while (pos + 8 <= wavBytes.size) {
            val chunkId = String(wavBytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(pos + 4).coerceAtLeast(0)
            val payloadStart = pos + 8
            if (chunkId == "fmt " && payloadStart + 16 <= wavBytes.size) {
                channels = buf.getShort(payloadStart + 2).toInt().coerceAtLeast(1)
                sampleRate = buf.getInt(payloadStart + 4).coerceAtLeast(8000)
                bitsPerSample = buf.getShort(payloadStart + 14).toInt().coerceAtLeast(8)
            } else if (chunkId == "data") {
                dataOffset = payloadStart
                dataSize = chunkSize.coerceAtMost(wavBytes.size - payloadStart)
                break
            }
            val paddedSize = if (chunkSize % 2 == 1) chunkSize + 1 else chunkSize
            val nextPos = payloadStart + paddedSize
            if (nextPos <= pos) break
            pos = nextPos
        }

        val safeData = wavBytes.copyOfRange(
            dataOffset.coerceIn(0, wavBytes.size),
            (dataOffset + dataSize).coerceIn(0, wavBytes.size),
        )
        return ParsedWav(sampleRate, channels, bitsPerSample, safeData)
    }

    fun buildWavBytes(pcmData: ByteArray, sampleRate: Int = 24000, channels: Int = 1, bitsPerSample: Int = 16): ByteArray {
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(pcmData.size + 36)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmData.size)
        }.array()
        return header + pcmData
    }

    fun computeDurationMs(audioFile: File): Long {
        if (!audioFile.exists()) return 0L
        return if (audioFile.extension.equals("wav", ignoreCase = true)) {
            parseWav(audioFile.readBytes()).durationMs
        } else {
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(audioFile.absolutePath)
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } catch (_: Exception) {
                0L
            } finally {
                retriever.release()
            }
        }
    }

    /**
     * Single-Call Quota Saver assembly:
     * Splits a continuous TTS WAV at natural silence valleys closest to each pause/SFX marker,
     * inserts exact zero-PCM silence buffers (0.7s / 1.5s / 2.5s), and overlays SFX with smooth
     * fade-in/fade-out and balanced gain.
     */
    fun assembleSingleCallTrack(
        rawWavBytes: ByteArray,
        plan: com.example.data.model.ParsedSynthesisPlan,
        sfxEngine: SfxSoundEngine,
    ): ByteArray {
        if (plan.pauseCues.isEmpty() && plan.sfxCues.isEmpty()) {
            return rawWavBytes
        }
        val parsed = parseWav(rawWavBytes)
        if (parsed.bitsPerSample != 16 || parsed.pcmBytes.size < 4) {
            return rawWavBytes
        }

        val sr = parsed.sampleRate
        var floats = pcm16ToFloats(parsed.pcmBytes)
        val totalOriginalSamples = floats.size

        // Track split insertion shifts so subsequent pauses and SFX cues stay sample-accurate
        data class AppliedShift(val originalSplitIdx: Int, val insertedSamples: Int)
        val appliedShifts = mutableListOf<AppliedShift>()

        val sortedPauses = plan.pauseCues.sortedBy { it.charOffsetNormalized }
        for (pause in sortedPauses) {
            val origApprox = (pause.charOffsetNormalized * totalOriginalSamples).toInt()
                .coerceIn(0, totalOriginalSamples)
            val shiftedApprox = origApprox + appliedShifts.filter { it.originalSplitIdx <= origApprox }.sumOf { it.insertedSamples }
            val splitAt = findNearestQuietValley(
                samples = floats,
                centerIdx = shiftedApprox,
                searchRadiusSamples = (totalOriginalSamples * 0.16f).toInt().coerceAtLeast(sr / 3),
                sampleRate = sr,
            )
            val silenceLen = (pause.durationSeconds * sr).toInt().coerceAtLeast(sr / 10)
            floats = insertSilenceWithCrossfade(floats, splitAt, silenceLen, sr)
            appliedShifts += AppliedShift(origApprox, silenceLen)
        }

        // Overlay SFX cues with smooth fade-in / fade-out and balanced volume
        if (plan.sfxCues.isNotEmpty()) {
            val sfxOverlays = plan.sfxCues.map { cue ->
                val origApprox = (cue.charOffsetNormalized * totalOriginalSamples).toInt()
                    .coerceIn(0, totalOriginalSamples)
                val shiftSum = appliedShifts.filter { it.originalSplitIdx <= origApprox }.sumOf { it.insertedSamples }
                val startSample = when {
                    cue.charOffsetNormalized <= 0.02f -> 0
                    cue.charOffsetNormalized >= 0.98f -> (floats.size - (sr * 0.15f).toInt()).coerceAtLeast(0)
                    else -> {
                        val approx = (origApprox + shiftSum).coerceIn(0, floats.size)
                        findNearestQuietValley(floats, approx, sr / 3, sr)
                    }
                }
                cue.sfxType to startSample
            }
            floats = overlaySfxList(floats, sfxOverlays, sfxEngine, sr)
        }

        return floatsToWavBytes(floats, sr)
    }

    /**
     * Multi-Segment assembly (when Quota Saver is OFF):
     * Stitches individual segment WAVs with exact silence durations & exact SFX placements.
     */
    fun assembleSegmentedTrack(
        segmentWavs: List<ByteArray>,
        plan: com.example.data.model.ParsedSynthesisPlan,
        sfxEngine: SfxSoundEngine,
    ): ByteArray {
        if (segmentWavs.isEmpty()) return ByteArray(0)
        val firstParsed = parseWav(segmentWavs.first())
        val sr = firstParsed.sampleRate

        val assembled = mutableListOf<Float>()
        val sfxOverlays = mutableListOf<Pair<com.example.data.model.SfxType, Int>>()

        segmentWavs.forEachIndexed { idx, wav ->
            val segPlan = plan.segments.getOrNull(idx)
            val pauseSec = if (idx > 0) (segPlan?.insertPauseBeforeSec ?: 0f) else 0f
            if (pauseSec > 0.05f) {
                val silenceLen = (pauseSec * sr).toInt()
                repeat(silenceLen) { assembled.add(0f) }
            }

            val boundaryStart = assembled.size
            segPlan?.sfxBefore?.forEach { sfx ->
                sfxOverlays += sfx to (boundaryStart - (sr * 0.06f).toInt()).coerceAtLeast(0)
            }

            val parsed = parseWav(wav)
            val segFloats = pcm16ToFloats(parsed.pcmBytes)
            applyEdgeMicroFade(segFloats, sr)
            for (sample in segFloats) {
                assembled.add(sample)
            }

            val boundaryEnd = assembled.size
            segPlan?.sfxAfter?.forEach { sfx ->
                sfxOverlays += sfx to (boundaryEnd - (sr * 0.12f).toInt()).coerceAtLeast(0)
            }
        }

        val combined = assembled.toFloatArray()
        val withSfx = if (sfxOverlays.isNotEmpty()) {
            overlaySfxList(combined, sfxOverlays, sfxEngine, sr)
        } else {
            combined
        }
        return floatsToWavBytes(withSfx, sr)
    }

    private fun findNearestQuietValley(
        samples: FloatArray,
        centerIdx: Int,
        searchRadiusSamples: Int,
        sampleRate: Int,
    ): Int {
        if (samples.isEmpty()) return 0
        val win = (sampleRate * 0.035f).toInt().coerceAtLeast(120)
        val minIdx = (centerIdx - searchRadiusSamples).coerceIn(win, (samples.size - win).coerceAtLeast(win))
        val maxIdx = (centerIdx + searchRadiusSamples).coerceIn(minIdx, (samples.size - win).coerceAtLeast(minIdx))
        if (maxIdx <= minIdx) return centerIdx.coerceIn(0, samples.size)

        var bestPos = centerIdx.coerceIn(minIdx, maxIdx)
        var lowestRms = Double.MAX_VALUE
        val step = (win / 3).coerceAtLeast(64)

        var pos = minIdx
        while (pos <= maxIdx) {
            var sum = 0.0
            val end = (pos + win).coerceAtMost(samples.size)
            for (k in pos until end) {
                val v = samples[k].toDouble()
                sum += v * v
            }
            val rms = sum / (end - pos).coerceAtLeast(1)
            // Slight bias toward centerIdx so distant pauses don't hijack a quiet spot
            val distPenalty = 1.0 + (abs(pos - centerIdx).toDouble() / searchRadiusSamples.coerceAtLeast(1)) * 0.25
            val score = rms * distPenalty
            if (score < lowestRms) {
                lowestRms = score
                bestPos = pos + win / 2
            }
            pos += step
        }
        return bestPos.coerceIn(0, samples.size)
    }

    private fun insertSilenceWithCrossfade(
        samples: FloatArray,
        splitAt: Int,
        silenceSamples: Int,
        sampleRate: Int,
    ): FloatArray {
        val safeSplit = splitAt.coerceIn(0, samples.size)
        val fadeLen = (sampleRate * 0.012f).toInt().coerceAtLeast(32)
        val out = FloatArray(samples.size + silenceSamples)

        System.arraycopy(samples, 0, out, 0, safeSplit)
        for (i in 0 until minOf(fadeLen, safeSplit)) {
            val g = i.toFloat() / fadeLen
            out[safeSplit - 1 - i] *= g
        }

        val afterStart = safeSplit + silenceSamples
        val remaining = samples.size - safeSplit
        if (remaining > 0) {
            System.arraycopy(samples, safeSplit, out, afterStart, remaining)
            for (i in 0 until minOf(fadeLen, remaining)) {
                val g = i.toFloat() / fadeLen
                out[afterStart + i] *= g
            }
        }
        return out
    }

    private fun overlaySfxList(
        voice: FloatArray,
        overlays: List<Pair<com.example.data.model.SfxType, Int>>,
        sfxEngine: SfxSoundEngine,
        sampleRate: Int,
    ): FloatArray {
        var maxLen = voice.size
        val loaded = overlays.map { (type, startIdx) ->
            val sfxFloats = sfxEngine.getOrCreateSfxSamples(type, sampleRate)
            val safeStart = startIdx.coerceAtLeast(0)
            if (safeStart + sfxFloats.size > maxLen) {
                maxLen = safeStart + sfxFloats.size
            }
            Triple(type, safeStart, sfxFloats)
        }

        val out = FloatArray(maxLen)
        System.arraycopy(voice, 0, out, 0, voice.size)

        loaded.forEach { (type, startIdx, sfxSamples) ->
            val mixGain = when (type) {
                com.example.data.model.SfxType.APPLAUSE,
                com.example.data.model.SfxType.RAIN,
                com.example.data.model.SfxType.CROWD -> 0.28f
                com.example.data.model.SfxType.BASS_DROP,
                com.example.data.model.SfxType.HEARTBEAT,
                com.example.data.model.SfxType.DRUMROLL -> 0.42f
                else -> 0.36f
            }
            val fadeInSamples = (sampleRate * 0.045f).toInt().coerceAtMost(sfxSamples.size / 4)
            val fadeOutSamples = (sampleRate * 0.090f).toInt().coerceAtMost(sfxSamples.size / 3)

            for (i in sfxSamples.indices) {
                val dstIdx = startIdx + i
                if (dstIdx >= out.size) break
                val fadeIn = if (i < fadeInSamples) i.toFloat() / fadeInSamples.coerceAtLeast(1) else 1f
                val distFromEnd = sfxSamples.size - 1 - i
                val fadeOut = if (distFromEnd < fadeOutSamples) distFromEnd.toFloat() / fadeOutSamples.coerceAtLeast(1) else 1f
                val sfxEnv = fadeIn * fadeOut
                // Subtle voice ducking (~14%) only while SFX has significant energy
                val voiceDuck = 1f - (0.14f * sfxEnv * abs(sfxSamples[i]).coerceIn(0f, 1f))
                val mixed = (out[dstIdx] * voiceDuck) + (sfxSamples[i] * mixGain * sfxEnv)
                out[dstIdx] = if (abs(mixed) > 0.90f) tanh(mixed.toDouble()).toFloat() else mixed
            }
        }
        return out
    }

    private fun applyEdgeMicroFade(samples: FloatArray, sampleRate: Int) {
        val fade = (sampleRate * 0.008f).toInt().coerceAtMost(samples.size / 4)
        for (i in 0 until fade) {
            val g = i.toFloat() / fade.coerceAtLeast(1)
            samples[i] *= g
            samples[samples.size - 1 - i] *= g
        }
    }

    fun pcm16ToFloats(pcmBytes: ByteArray): FloatArray {
        val sampleCount = pcmBytes.size / 2
        val samples = FloatArray(sampleCount)
        val inBuf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            samples[i] = inBuf.getShort(i * 2) / 32768f
        }
        return samples
    }

    fun downmixToMonoFloats(
        pcmBytes: ByteArray,
        channels: Int = 1,
        bitsPerSample: Int = 16,
    ): FloatArray {
        val ch = channels.coerceAtLeast(1)
        if (bitsPerSample == 8) {
            val frames = pcmBytes.size / ch
            val out = FloatArray(frames)
            for (f in 0 until frames) {
                var sum = 0f
                for (c in 0 until ch) {
                    val u = pcmBytes[f * ch + c].toInt() and 0xFF
                    sum += (u - 128) / 128f
                }
                out[f] = sum / ch
            }
            return out
        }
        val totalShorts = pcmBytes.size / 2
        val frames = totalShorts / ch
        val out = FloatArray(frames)
        val inBuf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frames) {
            var sum = 0f
            for (c in 0 until ch) {
                sum += inBuf.getShort((f * ch + c) * 2) / 32768f
            }
            out[f] = sum / ch
        }
        return out
    }

    fun resampleMonoFloats(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (input.isEmpty() || srcRate <= 0 || dstRate <= 0 || srcRate == dstRate) {
            return input
        }
        val outLen = ((input.size.toLong() * dstRate) / srcRate).toInt().coerceAtLeast(1)
        val out = FloatArray(outLen)
        val ratio = (input.size - 1).toDouble() / (outLen - 1).coerceAtLeast(1).toDouble()
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx0 = pos.toInt().coerceIn(0, input.lastIndex)
            val idx1 = (idx0 + 1).coerceAtMost(input.lastIndex)
            val frac = (pos - idx0).toFloat()
            out[i] = input[idx0] + (input[idx1] - input[idx0]) * frac
        }
        return out
    }

    fun floatsToWavBytes(samples: FloatArray, sampleRate: Int): ByteArray {
        val outBytes = ByteArray(samples.size * 2)
        val outBuf = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in samples.indices) {
            val clamped = (samples[i].coerceIn(-0.99f, 0.99f) * 32767f).toInt().toShort()
            outBuf.putShort(i * 2, clamped)
        }
        return buildWavBytes(outBytes, sampleRate = sampleRate, channels = 1, bitsPerSample = 16)
    }

    /**
     * Zero-API Studio Audio Cleaner DSP:
     * 1. 95 Hz High-Pass filter (removes AC hum, wind, handling rumble)
     * 2. Adaptive noise-floor downward expander (reduces room hiss/fan noise cleanly)
     * 3. Warm bass shelf (165 Hz) + Vocal clarity presence shelf (3.2 kHz)
     * 4. Smooth RMS dynamics compressor + broadcast loudness leveler (-16 dBFS) + soft limiter
     */
    fun cleanVoiceAudio(
        rawWavBytes: ByteArray,
        noiseReductionStrength: Float = 0.65f,
        bassGainDb: Float = 2.0f,
        clarityGainDb: Float = 3.0f,
        compressorStrength: Float = 0.55f,
    ): Pair<ByteArray, Long> {
        val parsed = parseWav(rawWavBytes)
        val rawMono = downmixToMonoFloats(parsed.pcmBytes, parsed.channels, parsed.bitsPerSample)
        if (rawMono.size < 32) {
            return rawWavBytes to parsed.durationMs
        }

        val sr = parsed.sampleRate
        val n = rawMono.size

        // 1. 95 Hz High-Pass Filter
        val rcHp = 1.0 / (2.0 * PI * 95.0)
        val dt = 1.0 / sr.toDouble()
        val hpAlpha = (rcHp / (rcHp + dt)).toFloat().coerceIn(0.70f, 0.995f)
        val hpf = FloatArray(n)
        var prevX = 0f
        var prevY = 0f
        for (i in 0 until n) {
            val x = rawMono[i]
            val y = hpAlpha * (prevY + x - prevX)
            hpf[i] = y
            prevX = x
            prevY = y
        }

        // 2. Estimate ambient noise floor using 20ms frames (12th percentile RMS)
        val frameSize = (sr * 0.020f).toInt().coerceAtLeast(160)
        val frameRmsList = ArrayList<Float>((n / frameSize) + 1)
        var offset = 0
        while (offset < n) {
            val end = (offset + frameSize).coerceAtMost(n)
            var sumSq = 0.0
            for (k in offset until end) {
                val v = hpf[k].toDouble()
                sumSq += v * v
            }
            frameRmsList += sqrt(sumSq / (end - offset)).toFloat()
            offset += frameSize
        }
        val sortedRms = frameRmsList.sorted()
        val noiseFloor = if (sortedRms.isNotEmpty()) {
            val p12 = sortedRms[(sortedRms.size * 0.12f).toInt().coerceIn(0, sortedRms.lastIndex)]
            val p75 = sortedRms[(sortedRms.size * 0.75f).toInt().coerceIn(0, sortedRms.lastIndex)]
            p12.coerceAtMost((p75 * 0.35f).coerceAtLeast(0.002f))
        } else {
            0.004f
        }

        // 3. Smooth downward expander for background noise reduction
        val nr = noiseReductionStrength.coerceIn(0f, 1f)
        val gateThreshold = (noiseFloor * (1.25f + nr * 2.1f)).coerceIn(0.003f, 0.055f)
        val minFloorGain = 1f - (nr * 0.88f) // down to -18 dB in quiet pauses
        val envAttack = (1.0 - kotlin.math.exp(-1.0 / (sr * 0.006))).toFloat()
        val envRelease = (1.0 - kotlin.math.exp(-1.0 / (sr * 0.095))).toFloat()
        val gainAttack = (1.0 - kotlin.math.exp(-1.0 / (sr * 0.005))).toFloat()
        val gainRelease = (1.0 - kotlin.math.exp(-1.0 / (sr * 0.075))).toFloat()

        val denoised = FloatArray(n)
        var sigEnv = 0f
        var gateGain = 1f
        for (i in 0 until n) {
            val a = abs(hpf[i])
            sigEnv += (if (a > sigEnv) envAttack else envRelease) * (a - sigEnv)
            val targetGain = if (nr <= 0.02f || sigEnv >= gateThreshold) {
                1f
            } else {
                val ratio = (sigEnv / gateThreshold.coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
                minFloorGain + (1f - minFloorGain) * (ratio * ratio)
            }
            gateGain += (if (targetGain > gateGain) gainAttack else gainRelease) * (targetGain - gateGain)
            denoised[i] = hpf[i] * gateGain
        }

        // 4. Warmth & Vocal Clarity EQ
        val bassBoost = (10.0.pow(bassGainDb.coerceIn(0f, 8f) / 20.0) - 1.0).toFloat()
        val clarityBoost = (10.0.pow(clarityGainDb.coerceIn(0f, 8f) / 20.0) - 1.0).toFloat()
        val lowAlpha = (2.0 * PI * 165.0 / sr).toFloat().coerceIn(0.001f, 0.5f)
        val highAlpha = (2.0 * PI * 3200.0 / sr).toFloat().coerceIn(0.05f, 0.9f)
        var lowState = 0f
        var highLowState = 0f
        val eqOut = FloatArray(n)
        for (i in 0 until n) {
            val x = denoised[i]
            lowState += lowAlpha * (x - lowState)
            highLowState += highAlpha * (x - highLowState)
            val highBand = x - highLowState
            eqOut[i] = x + (lowState * bassBoost) + (highBand * clarityBoost)
        }

        // 5. RMS Dynamics Compressor + Broadcast Leveler
        val comp = compressorStrength.coerceIn(0f, 1f)
        val compThreshold = 0.22f
        val compRatio = 1f + comp * 2.8f
        val compAtk = (1.0 - kotlin.math.exp(-1.0 / (sr * 0.008))).toFloat()
        val compRel = (1.0 - kotlin.math.exp(-1.0 / (sr * 0.140))).toFloat()
        var compEnv = 0f
        var sumSq = 0.0
        var peak = 0f

        for (i in 0 until n) {
            val x = eqOut[i]
            val a = abs(x)
            compEnv += (if (a > compEnv) compAtk else compRel) * (a - compEnv)
            val gain = if (comp > 0.02f && compEnv > compThreshold) {
                val excess = compEnv - compThreshold
                val compressed = compThreshold + excess / compRatio
                (compressed / compEnv.coerceAtLeast(1e-5f)).coerceIn(0.25f, 1f)
            } else {
                1f
            }
            val y = x * gain
            eqOut[i] = y
            sumSq += (y * y).toDouble()
            val ay = abs(y)
            if (ay > peak) peak = ay
        }

        if (peak > 1e-4f) {
            val rms = sqrt(sumSq / n).toFloat().coerceAtLeast(1e-4f)
            val targetRms = 0.17f
            val desiredGain = (targetRms / rms).coerceIn(0.85f, 3.4f)
            val maxSafeGain = (0.92f / peak).coerceAtMost(desiredGain)
            val finalGain = max(maxSafeGain, 0.9f.coerceAtMost(desiredGain))
            for (i in 0 until n) {
                val boosted = eqOut[i] * finalGain
                eqOut[i] = if (abs(boosted) > 0.85f) {
                    val sign = if (boosted >= 0f) 1f else -1f
                    sign * (0.85f + 0.13f * tanh(((abs(boosted) - 0.85f) / 0.13f).toDouble()).toFloat())
                } else {
                    boosted
                }
            }
        }

        val cleanedWav = floatsToWavBytes(eqOut, sr)
        val durMs = (n.toLong() * 1000L) / sr.coerceAtLeast(1)
        return cleanedWav to durMs
    }

    /**
     * Zero-API Voice + Background Music Mixer with Sidechain Auto-Ducking:
     * Loops/trims music seamlessly to match voice + short outro tail, computes a smooth
     * speech activity envelope on the voice track, and lowers music gain during active speech.
     */
    fun mixVoiceWithMusicAutoDuck(
        voiceWavBytes: ByteArray,
        musicWavBytes: ByteArray,
        musicBaseVolume: Float = 0.38f,
        autoDuckingEnabled: Boolean = true,
        duckDepth: Float = 0.72f,
    ): Pair<ByteArray, Long> {
        val voiceParsed = parseWav(voiceWavBytes)
        val musicParsed = parseWav(musicWavBytes)

        val voice = downmixToMonoFloats(voiceParsed.pcmBytes, voiceParsed.channels, voiceParsed.bitsPerSample)
        var music = downmixToMonoFloats(musicParsed.pcmBytes, musicParsed.channels, musicParsed.bitsPerSample)
        if (voice.isEmpty()) {
            return voiceWavBytes to voiceParsed.durationMs
        }
        if (music.isEmpty()) {
            return voiceWavBytes to voiceParsed.durationMs
        }

        val sr = voiceParsed.sampleRate
        if (musicParsed.sampleRate != sr) {
            music = resampleMonoFloats(music, musicParsed.sampleRate, sr)
        }

        val outroTailSamples = if (voice.size > sr) (sr * 1.1f).toInt() else 0
        val totalLen = voice.size + outroTailSamples
        val out = FloatArray(totalLen)

        // Build smooth speech envelope for sidechain ducking
        val speechAtk = (1.0 - kotlin.math.exp(-1.0 / (sr * 0.012))).toFloat()
        val speechRel = (1.0 - kotlin.math.exp(-1.0 / (sr * 0.240))).toFloat()
        var speechEnv = 0f

        val baseVol = musicBaseVolume.coerceIn(0f, 1f)
        val depth = duckDepth.coerceIn(0f, 0.90f)
        val fadeInSamples = (sr * 0.35f).toInt().coerceAtLeast(1)
        val fadeOutSamples = (sr * 1.10f).toInt().coerceAtLeast(1)

        for (i in 0 until totalLen) {
            val v = if (i < voice.size) voice[i] else 0f
            val absV = abs(v)
            val speechTarget = ((absV - 0.015f) / 0.065f).coerceIn(0f, 1f)
            speechEnv += (if (speechTarget > speechEnv) speechAtk else speechRel) * (speechTarget - speechEnv)

            val musicSample = music[i % music.size]
            val introEnv = if (i < fadeInSamples) i.toFloat() / fadeInSamples else 1f
            val distFromEnd = totalLen - 1 - i
            val outroEnv = if (distFromEnd < fadeOutSamples) distFromEnd.toFloat() / fadeOutSamples else 1f
            val duckMultiplier = if (autoDuckingEnabled) (1f - depth * speechEnv) else 1f

            val mixed = v + (musicSample * baseVol * duckMultiplier * introEnv * outroEnv)
            out[i] = if (abs(mixed) > 0.90f) tanh(mixed.toDouble()).toFloat() else mixed
        }

        val mixedWav = floatsToWavBytes(out, sr)
        val durMs = (totalLen.toLong() * 1000L) / sr.coerceAtLeast(1)
        return mixedWav to durMs
    }

    /**
     * Applies zero-API broadcast studio vocal mastering DSP to 16-bit PCM WAV bytes:
     * 1. DC-offset removal + subtle 75 Hz sub-rumble high-pass filter (preserves 100-220 Hz chest bass)
     * 2. Warm chest bass low-shelf (~155 Hz) using exact discrete 1-pole filter
     * 3. Band-limited vocal presence boost (2.4 kHz - 6.2 kHz) for crisp clarity without harsh hiss
     * 4. Gentle studio vocal compressor (2.2:1 soft ratio) for thick, natural ElevenLabs-style body
     * 5. Balanced RMS loudness normalization (-15.5 dBFS) + transparent true-peak ceiling limiter (no clipping)
     */
    fun masterWav(
        rawWavBytes: ByteArray,
        bassGainDb: Float,
        clarityGainDb: Float,
        normalizeVolume: Boolean,
    ): Pair<ByteArray, Long> {
        val parsed = parseWav(rawWavBytes)
        if (parsed.bitsPerSample != 16 || parsed.pcmBytes.size < 4) {
            return rawWavBytes to parsed.durationMs
        }

        val sampleCount = parsed.pcmBytes.size / 2
        val samples = FloatArray(sampleCount)
        val inBuf = ByteBuffer.wrap(parsed.pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        var dcSum = 0.0
        for (i in 0 until sampleCount) {
            val v = inBuf.getShort(i * 2) / 32768f
            samples[i] = v
            dcSum += v.toDouble()
        }
        val dcOffset = (dcSum / sampleCount.coerceAtLeast(1)).toFloat()

        // Natural Raw bypass: only remove DC offset and re-wrap cleanly with zero coloration
        if (bassGainDb <= 0.05f && clarityGainDb <= 0.05f && !normalizeVolume) {
            val outBytes = ByteArray(sampleCount * 2)
            val outBuf = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until sampleCount) {
                val clean = (samples[i] - dcOffset).coerceIn(-0.99f, 0.99f)
                outBuf.putShort(i * 2, (clean * 32767f).toInt().toShort())
            }
            val cleanWav = buildWavBytes(outBytes, parsed.sampleRate, parsed.channels, 16)
            return cleanWav to parsed.durationMs
        }

        val sr = parsed.sampleRate.toDouble().coerceAtLeast(8000.0)

        // 1. Subtle 75 Hz sub-rumble high-pass filter (clears mud while preserving warm 110-220 Hz chest bass)
        val rcHp = 1.0 / (2.0 * PI * 75.0)
        val dt = 1.0 / sr
        val hpAlpha = (rcHp / (rcHp + dt)).toFloat().coerceIn(0.80f, 0.996f)

        // 2. Exact discrete 1-pole filters for warm chest bass (155 Hz) and band-limited vocal presence (2.4k-6.2k Hz)
        val lowAlpha = (1.0 - kotlin.math.exp(-2.0 * PI * 155.0 / sr)).toFloat().coerceIn(0.005f, 0.5f)
        val presLowAlpha = (1.0 - kotlin.math.exp(-2.0 * PI * 2400.0 / sr)).toFloat().coerceIn(0.05f, 0.85f)
        val presHighAlpha = (1.0 - kotlin.math.exp(-2.0 * PI * 6200.0 / sr)).toFloat().coerceIn(0.10f, 0.95f)

        val bassBoost = (10.0.pow(bassGainDb.coerceIn(0f, 7.5f) / 20.0) - 1.0).toFloat()
        val clarityBoost = (10.0.pow(clarityGainDb.coerceIn(0f, 7.0f) / 20.0) - 1.0).toFloat()

        // 3. Gentle broadcast vocal compressor parameters (smooth leveling, zero pumping)
        val compThreshold = 0.24f
        val compRatio = 2.2f
        val compAtk = (1.0 - kotlin.math.exp(-1.0 / (sr * 0.010))).toFloat()
        val compRel = (1.0 - kotlin.math.exp(-1.0 / (sr * 0.120))).toFloat()

        var prevHpX = 0f
        var prevHpY = 0f
        var lowState = 0f
        var presLowState = 0f
        var presHighState = 0f
        var compEnv = 0f
        var sumSq = 0.0
        var peak = 0f

        for (i in 0 until sampleCount) {
            val raw = samples[i] - dcOffset

            // 75 Hz HPF
            val hpf = hpAlpha * (prevHpY + raw - prevHpX)
            prevHpX = raw
            prevHpY = hpf

            // Warm chest bass low-shelf
            lowState += lowAlpha * (hpf - lowState)

            // Band-limited vocal presence (2.4 kHz - 6.2 kHz) so consonants sparkle without harsh sibilance
            presLowState += presLowAlpha * (hpf - presLowState)
            presHighState += presHighAlpha * (hpf - presHighState)
            val presenceBand = presHighState - presLowState

            var shaped = hpf + (lowState * bassBoost) + (presenceBand * clarityBoost)

            // Gentle broadcast vocal compression
            val absShaped = abs(shaped)
            compEnv += (if (absShaped > compEnv) compAtk else compRel) * (absShaped - compEnv)
            if (compEnv > compThreshold) {
                val excess = compEnv - compThreshold
                val compressed = compThreshold + (excess / compRatio)
                val compGain = (compressed / compEnv.coerceAtLeast(1e-5f)).coerceIn(0.45f, 1f)
                shaped *= compGain
            }

            samples[i] = shaped
            sumSq += (shaped * shaped).toDouble()
            val ay = abs(shaped)
            if (ay > peak) peak = ay
        }

        // 4. Balanced RMS loudness normalizer + transparent true-peak ceiling limiter (linear below 0.88, max 0.96)
        if (normalizeVolume && sampleCount > 0 && peak > 1e-4f) {
            val rms = sqrt(sumSq / sampleCount).toFloat().coerceAtLeast(1e-4f)
            val targetRms = 0.168f // ~ -15.5 dBFS rich broadcast loudness
            val desiredGain = (targetRms / rms).coerceIn(0.85f, 2.8f)
            // Keep makeup gain well controlled so the limiter barely kisses loud peaks
            val maxSafeGain = (1.12f / peak).coerceAtMost(desiredGain)
            val finalGain = max(maxSafeGain, 0.92f.coerceAtMost(desiredGain))

            for (i in 0 until sampleCount) {
                val boosted = samples[i] * finalGain
                val ab = abs(boosted)
                samples[i] = if (ab > 0.88f) {
                    val sign = if (boosted >= 0f) 1f else -1f
                    sign * (0.88f + 0.08f * tanh(((ab - 0.88f) / 0.08f).toDouble()).toFloat())
                } else {
                    boosted
                }
            }
        } else if (peak > 0.95f) {
            val scale = 0.94f / peak
            for (i in 0 until sampleCount) {
                samples[i] *= scale
            }
        }

        val outBytes = ByteArray(sampleCount * 2)
        val outBuf = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            val clamped = (samples[i].coerceIn(-0.98f, 0.98f) * 32767f).toInt().toShort()
            outBuf.putShort(i * 2, clamped)
        }

        val masteredWav = buildWavBytes(outBytes, parsed.sampleRate, parsed.channels, 16)
        return masteredWav to parsed.durationMs
    }

    /**
     * Encodes WAV bytes into compressed AAC (.m4a) using Android MediaCodec + MediaMuxer.
     */
    suspend fun encodeWavToM4aFile(wavBytes: ByteArray, outputFile: File): Boolean = withContext(Dispatchers.IO) {
        val parsed = parseWav(wavBytes)
        if (parsed.pcmBytes.isEmpty()) return@withContext false

        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        try {
            if (outputFile.exists()) outputFile.delete()
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                parsed.sampleRate,
                parsed.channels,
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIndex = -1
            var muxerStarted = false

            val bufferInfo = MediaCodec.BufferInfo()
            var inputOffset = 0
            var inputDone = false
            var outputDone = false
            val bytesPerSampleFrame = parsed.channels * 2
            var totalSamplesPresented = 0L

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            if (inputOffset >= parsed.pcmBytes.size) {
                                val ptsUs = (totalSamplesPresented * 1_000_000L) / parsed.sampleRate
                                codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val chunkLen = minOf(inBuf.remaining(), parsed.pcmBytes.size - inputOffset)
                                inBuf.put(parsed.pcmBytes, inputOffset, chunkLen)
                                val ptsUs = (totalSamplesPresented * 1_000_000L) / parsed.sampleRate
                                codec.queueInputBuffer(inIdx, 0, chunkLen, ptsUs, 0)
                                inputOffset += chunkLen
                                totalSamplesPresented += chunkLen / bytesPerSampleFrame
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0 && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            true
        } catch (_: Exception) {
            false
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
    }

    suspend fun exportAudioToPublicMusic(
        context: Context,
        sourceFile: File,
        displayName: String,
        exportAsM4a: Boolean,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val safeBase = displayName.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(48).ifBlank { "voxstudio_audio" }
            val ext = if (exportAsM4a) "m4a" else "wav"
            val mime = if (exportAsM4a) "audio/mp4" else "audio/wav"
            val fileName = "${safeBase}_${System.currentTimeMillis() / 1000}.$ext"

            val tempExport = if (exportAsM4a && sourceFile.extension.equals("wav", ignoreCase = true)) {
                val m4aTmp = File(context.cacheDir, fileName)
                val ok = encodeWavToM4aFile(sourceFile.readBytes(), m4aTmp)
                if (!ok) {
                    return@withContext Result.failure(IllegalStateException("M4A hardware encoder unavailable on this device; please export WAV."))
                }
                m4aTmp
            } else {
                sourceFile
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Audio.Media.MIME_TYPE, mime)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/VoxStudio")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext Result.failure(IllegalStateException("Unable to create MediaStore destination."))

                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(tempExport).use { input ->
                        input.copyTo(out)
                    }
                } ?: return@withContext Result.failure(IllegalStateException("Unable to open MediaStore output stream."))

                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } else {
                val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "VoxStudio")
                if (!outDir.exists()) outDir.mkdirs()
                val dest = File(outDir, fileName)
                tempExport.copyTo(dest, overwrite = true)
            }

            if (tempExport != sourceFile && tempExport.exists()) {
                tempExport.delete()
            }
            Result.success(fileName)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
