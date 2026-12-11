package com.example.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val TAG = "AudioDecoderHelper"
private const val MAX_DECODE_DURATION_SECONDS = 180

object AudioDecoderHelper {

    /**
     * Decodes any picked audio Uri (WAV, MP3, M4A, AAC, OGG, FLAC) into a clean
     * 24kHz Mono 16-bit PCM WAV file without requiring broad storage permissions.
     */
    suspend fun decodeAudioUriToNormalizedWav(
        context: Context,
        uri: Uri,
        destWavFile: File,
        targetSampleRate: Int = 24000,
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val headerPeek = ByteArray(12)
            val readCount = context.contentResolver.openInputStream(uri)?.use { it.read(headerPeek) } ?: 0
            if (readCount >= 12 &&
                headerPeek[0] == 'R'.code.toByte() &&
                headerPeek[1] == 'I'.code.toByte() &&
                headerPeek[2] == 'F'.code.toByte() &&
                headerPeek[3] == 'F'.code.toByte()
            ) {
                val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@withContext Result.failure(IllegalStateException("Unable to read selected WAV file."))
                val normalized = normalizeWavBytes(rawBytes, targetSampleRate)
                destWavFile.parentFile?.mkdirs()
                destWavFile.writeBytes(normalized)
                return@withContext Result.success(destWavFile)
            }

            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                ?: return@withContext Result.failure(IllegalStateException("Unable to open selected audio file."))

            val wavBytes = pfd.use { fd ->
                decodeWithMediaExtractor(
                    configureSource = { extractor -> extractor.setDataSource(fd.fileDescriptor) },
                    targetSampleRate = targetSampleRate,
                )
            }
            destWavFile.parentFile?.mkdirs()
            destWavFile.writeBytes(wavBytes)
            Result.success(destWavFile)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decode audio Uri", e)
            Result.failure(e)
        }
    }

    /**
     * Normalizes an audio file on disk (WAV, MP3, FLAC, OGG, M4A) returned from remote APIs
     * into 24kHz Mono 16-bit PCM WAV bytes for reliable playback and M4A export.
     */
    suspend fun decodeAudioFileToNormalizedWavBytes(
        sourceFile: File,
        targetSampleRate: Int = 24000,
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        try {
            if (!sourceFile.exists() || sourceFile.length() < 16L) {
                return@withContext Result.failure(IllegalStateException("Downloaded audio file is empty."))
            }
            val head = ByteArray(12)
            sourceFile.inputStream().use { it.read(head) }
            if (head[0] == 'R'.code.toByte() &&
                head[1] == 'I'.code.toByte() &&
                head[2] == 'F'.code.toByte() &&
                head[3] == 'F'.code.toByte()
            ) {
                return@withContext Result.success(normalizeWavBytes(sourceFile.readBytes(), targetSampleRate))
            }

            val wavBytes = decodeWithMediaExtractor(
                configureSource = { extractor -> extractor.setDataSource(sourceFile.absolutePath) },
                targetSampleRate = targetSampleRate,
            )
            Result.success(wavBytes)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decode audio file ${sourceFile.name}", e)
            Result.failure(e)
        }
    }

    fun normalizeWavBytes(rawWavBytes: ByteArray, targetSampleRate: Int = 24000): ByteArray {
        val parsed = StudioAudioProcessor.parseWav(rawWavBytes)
        val monoFloats = StudioAudioProcessor.downmixToMonoFloats(
            pcmBytes = parsed.pcmBytes,
            channels = parsed.channels,
            bitsPerSample = parsed.bitsPerSample,
        )
        val resampled = if (parsed.sampleRate != targetSampleRate && monoFloats.isNotEmpty()) {
            StudioAudioProcessor.resampleMonoFloats(monoFloats, parsed.sampleRate, targetSampleRate)
        } else {
            monoFloats
        }
        return StudioAudioProcessor.floatsToWavBytes(resampled, targetSampleRate)
    }

    private fun decodeWithMediaExtractor(
        configureSource: (MediaExtractor) -> Unit,
        targetSampleRate: Int,
    ): ByteArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            configureSource(extractor)
            var audioTrackIdx = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIdx < 0 || audioFormat == null) {
                throw IllegalStateException("No audio stream found in the selected file.")
            }

            val mime = audioFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalStateException("Unsupported audio format.")
            extractor.selectTrack(audioTrackIdx)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            var srcSampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                targetSampleRate
            }
            var srcChannels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                1
            }
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            val maxSamplesPerChannel = MAX_DECODE_DURATION_SECONDS * targetSampleRate
            val monoStream = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var idleCycles = 0

            while (!outputDone && idleCycles < 800) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                            outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)
                        ) {
                            pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                        idleCycles = 0
                    }

                    outIdx >= 0 -> {
                        idleCycles = 0
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val chunk = ByteArray(info.size)
                            outBuf.get(chunk)
                            appendChunkDownmixedPcm16(chunk, srcChannels, pcmEncoding, monoStream)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                        val approxResampledLen =
                            ((monoStream.size() / 2L) * targetSampleRate / srcSampleRate.coerceAtLeast(8000)).toInt()
                        if (approxResampledLen >= maxSamplesPerChannel) {
                            outputDone = true
                        }
                    }

                    else -> {
                        idleCycles++
                    }
                }
            }

            val monoPcmBytes = monoStream.toByteArray()
            if (monoPcmBytes.size < 4) {
                throw IllegalStateException("Decoded audio was empty. Try a standard WAV or MP3 file.")
            }

            val monoFloats = StudioAudioProcessor.downmixToMonoFloats(monoPcmBytes, channels = 1, bitsPerSample = 16)
            val resampled = if (srcSampleRate != targetSampleRate) {
                StudioAudioProcessor.resampleMonoFloats(monoFloats, srcSampleRate, targetSampleRate)
            } else {
                monoFloats
            }
            return StudioAudioProcessor.floatsToWavBytes(resampled, targetSampleRate)
        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {
            }
            try {
                codec?.release()
            } catch (_: Exception) {
            }
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun appendChunkDownmixedPcm16(
        chunk: ByteArray,
        channels: Int,
        pcmEncoding: Int,
        outStream: ByteArrayOutputStream,
    ) {
        val buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val totalFloats = chunk.size / 4
            val frames = totalFloats / channels
            for (f in 0 until frames) {
                var sum = 0f
                for (c in 0 until channels) {
                    sum += buf.getFloat((f * channels + c) * 4)
                }
                val mono = (sum / channels).coerceIn(-1f, 1f)
                val s = (mono * 32767f).toInt().toShort()
                outStream.write(s.toInt() and 0xFF)
                outStream.write((s.toInt() shr 8) and 0xFF)
            }
        } else {
            val totalShorts = chunk.size / 2
            val frames = totalShorts / channels
            for (f in 0 until frames) {
                var sum = 0
                for (c in 0 until channels) {
                    sum += buf.getShort((f * channels + c) * 2).toInt()
                }
                val s = (sum / channels).coerceIn(-32768, 32767).toShort()
                outStream.write(s.toInt() and 0xFF)
                outStream.write((s.toInt() shr 8) and 0xFF)
            }
        }
    }
}
