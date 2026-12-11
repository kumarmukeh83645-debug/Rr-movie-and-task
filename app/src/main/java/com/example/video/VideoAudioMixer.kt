package com.example.video

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.util.Log
import com.example.audio.AudioDecoderHelper
import com.example.audio.StudioAudioProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlin.math.tanh

private const val TAG = "VideoAudioMixer"
private const val EXPORT_SAMPLE_RATE = 44100

data class VideoSourceMetadata(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val hasAudio: Boolean,
)

object VideoAudioMixer {

    suspend fun inspectVideo(context: Context, uri: Uri): Result<VideoSourceMetadata> = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        val extractor = MediaExtractor()
        try {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                ?: return@withContext Result.failure(IllegalStateException("Unable to open selected video."))
            pfd.use { fd ->
                retriever.setDataSource(fd.fileDescriptor)
                val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 720
                val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1280
                val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0

                extractor.setDataSource(fd.fileDescriptor)
                var hasAudio = false
                for (i in 0 until extractor.trackCount) {
                    val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        hasAudio = true
                        break
                    }
                }
                if (dur <= 0L) {
                    return@withContext Result.failure(IllegalStateException("Selected file has 0 ms duration or unsupported codec."))
                }
                Result.success(
                    VideoSourceMetadata(
                        durationMs = dur,
                        width = w,
                        height = h,
                        rotationDegrees = rot,
                        hasAudio = hasAudio,
                    )
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "inspectVideo failed", e)
            Result.failure(e)
        } finally {
            try { retriever.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    suspend fun extractThumbnailStrip(
        context: Context,
        uri: Uri,
        durationMs: Long,
        count: Int = 14,
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        if (durationMs <= 0L || count <= 0) return@withContext emptyList()
        val retriever = MediaMetadataRetriever()
        val thumbs = mutableListOf<Bitmap>()
        try {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return@withContext emptyList()
            pfd.use { fd ->
                retriever.setDataSource(fd.fileDescriptor)
                val stepUs = (durationMs * 1000L) / count.coerceAtLeast(1)
                for (i in 0 until count) {
                    coroutineContext.ensureActive()
                    val timeUs = (i * stepUs + stepUs / 2L).coerceAtMost((durationMs * 1000L - 10_000L).coerceAtLeast(0L))
                    val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(
                            timeUs,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            128,
                            128,
                        )
                    } else {
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?.let { bmp -> Bitmap.createScaledBitmap(bmp, 96, 96, true).also { if (it !== bmp) bmp.recycle() } }
                    }
                    if (raw != null) thumbs += raw
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Thumbnail strip extraction partial failure", e)
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
        thumbs
    }

    /**
     * Builds the mixed 44.1 kHz Mono FloatArray covering [0 .. timeline.totalTimelineDurationMs]:
     * - Original video audio (sliced cleanly to kept timeline segments, speed-scaled by timeline.speed, scaled by originalVolume)
     * - Attached AI / Cloned Voice audio (scaled by voiceVolume)
     * Returns null if neither track produces audible sound.
     */
    suspend fun buildMixedTimelineAudio44k(
        context: Context,
        videoUri: Uri,
        timeline: VideoTimelineState,
        audioMix: AudioMixConfig,
        attachedVoiceFile: File?,
    ): FloatArray? = withContext(Dispatchers.IO) {
        val totalTimelineMs = timeline.totalTimelineDurationMs.coerceAtLeast(100L)
        val totalOutSamples = ((totalTimelineMs * EXPORT_SAMPLE_RATE) / 1000L).toInt().coerceAtLeast(1)

        val wantsOrig = !audioMix.originalMuted && audioMix.originalVolume > 0.01f
        val wantsVoice = attachedVoiceFile != null && attachedVoiceFile.exists() &&
            !audioMix.voiceMuted && audioMix.voiceVolume > 0.01f

        if (!wantsOrig && !wantsVoice) return@withContext null

        val origOut = if (wantsOrig) {
            decodeVideoSegmentsAsTimelineFloats(
                context = context,
                videoUri = videoUri,
                timeline = timeline,
                totalOutSamples = totalOutSamples,
            )
        } else {
            null
        }

        val voiceFloats = if (wantsVoice && attachedVoiceFile != null) {
            loadAudioFileAsFloats44k(attachedVoiceFile)
        } else {
            null
        }

        if ((origOut == null || origOut.isEmpty()) && (voiceFloats == null || voiceFloats.isEmpty())) {
            return@withContext null
        }

        val mixed = FloatArray(totalOutSamples)
        val oGain = if (wantsOrig) audioMix.originalVolume else 0f
        val vGain = if (wantsVoice) audioMix.voiceVolume else 0f

        for (i in 0 until totalOutSamples) {
            var sum = 0f
            if (origOut != null && i < origOut.size) {
                sum += origOut[i] * oGain
            }
            if (voiceFloats != null && i < voiceFloats.size) {
                sum += voiceFloats[i] * vGain
            }
            mixed[i] = if (kotlin.math.abs(sum) > 0.92f) tanh(sum.toDouble()).toFloat() else sum
        }
        mixed
    }

    private fun decodeVideoSegmentsAsTimelineFloats(
        context: Context,
        videoUri: Uri,
        timeline: VideoTimelineState,
        totalOutSamples: Int,
    ): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            val pfd = context.contentResolver.openFileDescriptor(videoUri, "r") ?: return null
            pfd.use { fd ->
                extractor.setDataSource(fd.fileDescriptor)
                var audioIdx = -1
                var audioFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        audioIdx = i
                        audioFormat = fmt
                        break
                    }
                }
                if (audioIdx < 0 || audioFormat == null) return null

                val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: return null
                extractor.selectTrack(audioIdx)

                var srcSampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else 44100
                var srcChannels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                } else 1
                var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

                codec = MediaCodec.createDecoderByType(mime)
                codec!!.configure(audioFormat, null, null, 0)
                codec!!.start()

                val timelineFloats = mutableListOf<Float>()
                val segments = timeline.segments
                val info = MediaCodec.BufferInfo()

                for (seg in segments) {
                    extractor.seekTo((seg.sourceStartMs * 1000L).coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    codec!!.flush()

                    val segPcm = ByteArrayOutputStream()
                    var inputDone = false
                    var outputDone = false
                    var idle = 0
                    val segEndUs = seg.sourceEndMs * 1000L
                    val segStartUs = seg.sourceStartMs * 1000L

                    while (!outputDone && idle < 600) {
                        if (!inputDone) {
                            val inIdx = codec!!.dequeueInputBuffer(8_000L)
                            if (inIdx >= 0) {
                                val inBuf = codec!!.getInputBuffer(inIdx)
                                if (inBuf != null) {
                                    inBuf.clear()
                                    val sampleTimeUs = extractor.sampleTime
                                    val size = extractor.readSampleData(inBuf, 0)
                                    if (size < 0 || (sampleTimeUs > segEndUs + 250_000L)) {
                                        codec!!.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                        inputDone = true
                                    } else {
                                        codec!!.queueInputBuffer(inIdx, 0, size, sampleTimeUs, 0)
                                        extractor.advance()
                                    }
                                }
                            }
                        }

                        val outIdx = codec!!.dequeueOutputBuffer(info, 8_000L)
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val outFmt = codec!!.outputFormat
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
                                idle = 0
                            }
                            outIdx >= 0 -> {
                                idle = 0
                                val outBuf = codec!!.getOutputBuffer(outIdx)
                                val ptsUs = info.presentationTimeUs
                                if (outBuf != null && info.size > 0 && ptsUs + 40_000L >= segStartUs && ptsUs <= segEndUs) {
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    val chunk = ByteArray(info.size)
                                    outBuf.get(chunk)
                                    appendChunkAsMonoPcm16(chunk, srcChannels, pcmEncoding, segPcm)
                                }
                                codec!!.releaseOutputBuffer(outIdx, false)
                                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || ptsUs > segEndUs) {
                                    outputDone = true
                                }
                            }
                            else -> idle++
                        }
                    }

                    val segRawFloats = StudioAudioProcessor.downmixToMonoFloats(
                        segPcm.toByteArray(),
                        channels = 1,
                        bitsPerSample = 16,
                    )
                    if (segRawFloats.isNotEmpty()) {
                        // Resample + time-scale cleanly for speed (0.5x..2.0x)
                        val effectiveSourceRate = (srcSampleRate * timeline.speed).roundToInt().coerceIn(8000, 192000)
                        val scaled = StudioAudioProcessor.resampleMonoFloats(
                            segRawFloats,
                            srcRate = effectiveSourceRate,
                            dstRate = EXPORT_SAMPLE_RATE,
                        )
                        scaled.forEach { timelineFloats.add(it) }
                    }
                }

                val out = FloatArray(totalOutSamples)
                val copyCount = minOf(totalOutSamples, timelineFloats.size)
                for (i in 0 until copyCount) {
                    out[i] = timelineFloats[i]
                }
                out
            }
        } catch (e: Exception) {
            Log.w(TAG, "Video original audio decode failed (continuing without original audio)", e)
            null
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private suspend fun loadAudioFileAsFloats44k(file: File): FloatArray? {
        val wavRes = AudioDecoderHelper.decodeAudioFileToNormalizedWavBytes(
            sourceFile = file,
            targetSampleRate = EXPORT_SAMPLE_RATE,
        )
        val wavBytes = wavRes.getOrNull() ?: return null
        val parsed = StudioAudioProcessor.parseWav(wavBytes)
        return StudioAudioProcessor.downmixToMonoFloats(
            pcmBytes = parsed.pcmBytes,
            channels = parsed.channels,
            bitsPerSample = parsed.bitsPerSample,
        )
    }

    /**
     * Encodes mixed 44.1 kHz Mono FloatArray to an AAC `.m4a` file ready for fast MP4 muxing.
     */
    suspend fun encodeFloatsToM4a(
        floats: FloatArray,
        destM4aFile: File,
        onProgress: (Float) -> Unit = {},
    ): Result<File> = withContext(Dispatchers.IO) {
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        try {
            val pcm16 = ByteArray(floats.size * 2)
            val bb = ByteBuffer.wrap(pcm16).order(ByteOrder.LITTLE_ENDIAN)
            for (s in floats) {
                bb.putShort((s.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            }

            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, EXPORT_SAMPLE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            muxer = MediaMuxer(destM4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIdx = -1
            var muxerStarted = false
            val info = MediaCodec.BufferInfo()
            var offset = 0
            var inputDone = false
            var outputDone = false
            var samplesFed = 0L

            while (!outputDone) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val inIdx = encoder.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = encoder.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        if (offset >= pcm16.size) {
                            encoder.queueInputBuffer(inIdx, 0, 0, (samplesFed * 1_000_000L) / EXPORT_SAMPLE_RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val chunk = minOf(inBuf.capacity(), pcm16.size - offset)
                            inBuf.put(pcm16, offset, chunk)
                            val ptsUs = (samplesFed * 1_000_000L) / EXPORT_SAMPLE_RATE
                            encoder.queueInputBuffer(inIdx, 0, chunk, ptsUs, 0)
                            offset += chunk
                            samplesFed += chunk / 2L
                            onProgress((offset.toFloat() / pcm16.size.coerceAtLeast(1)).coerceIn(0f, 1f))
                        }
                    }
                }

                val outIdx = encoder.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            trackIdx = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = encoder.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            muxer.writeSampleData(trackIdx, outBuf, info)
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            Result.success(destM4aFile)
        } catch (e: Exception) {
            Log.e(TAG, "encodeFloatsToM4a failed", e)
            Result.failure(e)
        } finally {
            try { encoder?.stop() } catch (_: Exception) {}
            try { encoder?.release() } catch (_: Exception) {}
            try { muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
    }

    private fun appendChunkAsMonoPcm16(
        chunk: ByteArray,
        channels: Int,
        pcmEncoding: Int,
        outStream: ByteArrayOutputStream,
    ) {
        val buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val frames = (chunk.size / 4) / channels
            for (f in 0 until frames) {
                var sum = 0f
                for (c in 0 until channels) {
                    sum += buf.getFloat((f * channels + c) * 4)
                }
                val s = ((sum / channels).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                outStream.write(s.toInt() and 0xFF)
                outStream.write((s.toInt() shr 8) and 0xFF)
            }
        } else {
            val frames = (chunk.size / 2) / channels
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
