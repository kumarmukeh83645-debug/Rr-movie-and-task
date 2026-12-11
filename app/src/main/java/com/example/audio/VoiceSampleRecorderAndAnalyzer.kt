package com.example.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val TAG = "VoiceSampleRecorder"

enum class VoiceQualityStatus {
    GOOD,
    TOO_SHORT,
    TOO_QUIET,
    CLIPPING,
}

data class VoiceSampleQualityReport(
    val durationSec: Float,
    val rmsDb: Float,
    val peakDb: Float,
    val clippingPercent: Float,
    val status: VoiceQualityStatus,
    val summaryLabel: String,
    val detailMessage: String,
)

data class LiveRecordingState(
    val isRecording: Boolean = false,
    val elapsedMs: Long = 0L,
    val maxDurationMs: Long = 30_000L,
    val minRecommendedMs: Long = 10_000L,
    val waveformBars: List<Float> = List(44) { 0.06f },
    val errorMessage: String? = null,
)

object VoiceSampleQualityAnalyzer {

    fun analyzeWavBytes(wavBytes: ByteArray): VoiceSampleQualityReport {
        val parsed = StudioAudioProcessor.parseWav(wavBytes)
        val floats = StudioAudioProcessor.downmixToMonoFloats(
            pcmBytes = parsed.pcmBytes,
            channels = parsed.channels,
            bitsPerSample = parsed.bitsPerSample,
        )
        return analyzePcmQuality(floats, parsed.sampleRate)
    }

    fun analyzePcmQuality(samples: FloatArray, sampleRate: Int): VoiceSampleQualityReport {
        if (samples.isEmpty() || sampleRate <= 0) {
            return VoiceSampleQualityReport(
                durationSec = 0f,
                rmsDb = -90f,
                peakDb = -90f,
                clippingPercent = 0f,
                status = VoiceQualityStatus.TOO_SHORT,
                summaryLabel = "No Audio Detected",
                detailMessage = "Record 10–30 seconds of speech or upload a WAV / MP3 file.",
            )
        }

        val durationSec = samples.size.toFloat() / sampleRate.toFloat()
        var sumSq = 0.0
        var peak = 0f
        var clippedCount = 0

        for (s in samples) {
            val a = abs(s)
            sumSq += (s * s).toDouble()
            if (a > peak) peak = a
            if (a >= 0.985f) clippedCount++
        }

        val rms = sqrt(sumSq / samples.size).toFloat().coerceAtLeast(1e-5f)
        val rmsDb = (20.0 * log10(rms.toDouble())).toFloat().coerceIn(-90f, 0f)
        val peakDb = (20.0 * log10(peak.coerceAtLeast(1e-5f).toDouble())).toFloat().coerceIn(-90f, 0f)
        val clippingPct = (clippedCount.toFloat() * 100f) / samples.size.toFloat()

        return when {
            durationSec < 6.0f -> VoiceSampleQualityReport(
                durationSec = durationSec,
                rmsDb = rmsDb,
                peakDb = peakDb,
                clippingPercent = clippingPct,
                status = VoiceQualityStatus.TOO_SHORT,
                summaryLabel = "Too Short (${String.format(Locale.US, "%.1fs", durationSec)})",
                detailMessage = "Sample is under 6 seconds. Record or upload 10–30 seconds for accurate voice cloning.",
            )

            clippingPct > 1.5f -> VoiceSampleQualityReport(
                durationSec = durationSec,
                rmsDb = rmsDb,
                peakDb = peakDb,
                clippingPercent = clippingPct,
                status = VoiceQualityStatus.CLIPPING,
                summaryLabel = "Clipping Detected (${String.format(Locale.US, "%.1f%%", clippingPct)})",
                detailMessage = "Audio is distorting at the mic input. Step back slightly or use Audio Cleaner before cloning.",
            )

            rmsDb < -36.0f -> VoiceSampleQualityReport(
                durationSec = durationSec,
                rmsDb = rmsDb,
                peakDb = peakDb,
                clippingPercent = clippingPct,
                status = VoiceQualityStatus.TOO_QUIET,
                summaryLabel = "Too Quiet (${rmsDb.roundToInt()} dBFS)",
                detailMessage = "Speech level is too low (${rmsDb.roundToInt()} dBFS). Speak closer to your mic or boost with Audio Cleaner.",
            )

            else -> VoiceSampleQualityReport(
                durationSec = durationSec,
                rmsDb = rmsDb,
                peakDb = peakDb,
                clippingPercent = clippingPct,
                status = VoiceQualityStatus.GOOD,
                summaryLabel = "Good Sample Quality",
                detailMessage = "${String.format(Locale.US, "%.1fs", durationSec)} • Level ${rmsDb.roundToInt()} dBFS • ${String.format(Locale.US, "%.2f%%", clippingPct)} clip",
            )
        }
    }
}

class LiveVoiceRecorder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var recordingJob: Job? = null

    private val _state = MutableStateFlow(LiveRecordingState())
    val state: StateFlow<LiveRecordingState> = _state.asStateFlow()

    @SuppressLint("MissingPermission")
    fun startRecording(
        outputWavFile: File,
        onFinished: (Result<File>) -> Unit,
    ) {
        if (_state.value.isRecording) return

        recordingJob = scope.launch {
            var recorder: AudioRecord? = null
            val pcmBufferStream = ByteArrayOutputStream()
            var sampleRate = 24000

            try {
                val candidateRates = listOf(24000, 16000)
                for (rate in candidateRates) {
                    val minBuf = AudioRecord.getMinBufferSize(
                        rate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    )
                    if (minBuf > 0) {
                        val candidate = AudioRecord(
                            MediaRecorder.AudioSource.MIC,
                            rate,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            (minBuf * 2).coerceAtLeast(4096),
                        )
                        if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                            recorder = candidate
                            sampleRate = rate
                            break
                        } else {
                            candidate.release()
                        }
                    }
                }

                val activeRecorder = recorder
                    ?: throw IllegalStateException("Microphone AudioRecord initialization failed.")

                val maxDurationMs = 30_000L
                val bars = ArrayDeque<Float>(44).apply { repeat(44) { addLast(0.06f) } }
                val readShortBuf = ShortArray(sampleRate / 20) // 50ms chunks (~20fps waveform)
                val startedAtMs = System.currentTimeMillis()

                _state.value = LiveRecordingState(
                    isRecording = true,
                    elapsedMs = 0L,
                    maxDurationMs = maxDurationMs,
                    waveformBars = bars.toList(),
                )

                activeRecorder.startRecording()

                while (isActive && _state.value.isRecording) {
                    val elapsed = System.currentTimeMillis() - startedAtMs
                    if (elapsed >= maxDurationMs) {
                        break
                    }

                    val readShorts = activeRecorder.read(readShortBuf, 0, readShortBuf.size)
                    if (readShorts > 0) {
                        val byteBuf = ByteBuffer.allocate(readShorts * 2).order(ByteOrder.LITTLE_ENDIAN)
                        var sumSq = 0.0
                        for (i in 0 until readShorts) {
                            val s = readShortBuf[i]
                            byteBuf.putShort(s)
                            val f = s / 32768.0
                            sumSq += f * f
                        }
                        pcmBufferStream.write(byteBuf.array())

                        val rms = sqrt(sumSq / readShorts).toFloat()
                        val normalizedBar = (rms * 4.5f).coerceIn(0.06f, 1.0f)
                        if (bars.size >= 44) bars.removeFirst()
                        bars.addLast(normalizedBar)

                        _state.update {
                            it.copy(
                                elapsedMs = elapsed,
                                waveformBars = bars.toList(),
                            )
                        }
                    }
                }

                try {
                    activeRecorder.stop()
                } catch (_: Exception) {
                }

                val rawPcm = pcmBufferStream.toByteArray()
                if (rawPcm.size < sampleRate) {
                    throw IllegalStateException("Recorded sample was empty. Please speak into the microphone.")
                }

                val rawFloats = StudioAudioProcessor.downmixToMonoFloats(rawPcm, channels = 1, bitsPerSample = 16)
                val normalizedFloats = if (sampleRate != 24000) {
                    StudioAudioProcessor.resampleMonoFloats(rawFloats, sampleRate, 24000)
                } else {
                    rawFloats
                }
                val wavBytes = StudioAudioProcessor.floatsToWavBytes(normalizedFloats, 24000)
                outputWavFile.parentFile?.mkdirs()
                outputWavFile.writeBytes(wavBytes)

                _state.value = LiveRecordingState(
                    isRecording = false,
                    elapsedMs = (normalizedFloats.size * 1000L) / 24000L,
                    waveformBars = bars.toList(),
                )
                withContext(Dispatchers.Main) {
                    onFinished(Result.success(outputWavFile))
                }
            } catch (e: SecurityException) {
                Log.e(TAG, "Microphone permission missing", e)
                _state.value = LiveRecordingState(
                    isRecording = false,
                    errorMessage = "Microphone permission is required to record a voice sample.",
                )
                withContext(Dispatchers.Main) {
                    onFinished(Result.failure(e))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Recording failed", e)
                _state.value = LiveRecordingState(
                    isRecording = false,
                    errorMessage = e.localizedMessage ?: "Recording failed.",
                )
                withContext(Dispatchers.Main) {
                    onFinished(Result.failure(e))
                }
            } finally {
                try {
                    recorder?.release()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun stopRecording() {
        _state.update { it.copy(isRecording = false) }
    }

    fun release() {
        stopRecording()
        recordingJob?.cancel()
        scope.cancel()
    }
}
