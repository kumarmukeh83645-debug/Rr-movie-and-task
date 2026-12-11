package com.example.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.util.Log
import java.io.File
import java.nio.ByteBuffer

private const val TAG = "VideoAudioExtractor"
private const val MAX_WHISPER_BYTES = 24L * 1024L * 1024L

object VideoAudioExtractor {

    /**
     * Extracts the compressed audio track from a picked video URI into a compact .m4a file
     * without requiring broad storage permissions (uses ContentResolver FD).
     * Falls back to copying the raw media stream if <= 24 MB and direct muxing isn't supported.
     */
    fun extractAudioForWhisper(context: Context, videoUri: Uri): Result<File> {
        val outDir = File(context.cacheDir, "whisper_tmp").apply { if (!exists()) mkdirs() }
        outDir.listFiles()?.forEach { it.delete() }
        val outAudioFile = File(outDir, "caption_audio_${System.currentTimeMillis()}.m4a")

        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            val pfd = context.contentResolver.openFileDescriptor(videoUri, "r")
                ?: return Result.failure(IllegalStateException("Unable to open selected video."))

            pfd.use { fd ->
                extractor.setDataSource(fd.fileDescriptor)
                var audioTrackIdx = -1
                var audioFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        audioTrackIdx = i
                        audioFormat = format
                        break
                    }
                }

                if (audioTrackIdx >= 0 && audioFormat != null) {
                    extractor.selectTrack(audioTrackIdx)
                    val mediaMuxer = MediaMuxer(outAudioFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    muxer = mediaMuxer
                    val muxTrackIdx = mediaMuxer.addTrack(audioFormat)
                    mediaMuxer.start()

                    val buffer = ByteBuffer.allocate(512 * 1024)
                    val bufferInfo = MediaCodec.BufferInfo()
                    var totalBytesWritten = 0L

                    while (true) {
                        bufferInfo.offset = 0
                        val sampleSize = extractor.readSampleData(buffer, 0)
                        if (sampleSize < 0) {
                            break
                        }
                        if (totalBytesWritten + sampleSize > MAX_WHISPER_BYTES) {
                            break
                        }
                        bufferInfo.size = sampleSize
                        bufferInfo.presentationTimeUs = extractor.sampleTime
                        @Suppress("WrongConstant")
                        bufferInfo.flags = extractor.sampleFlags
                        mediaMuxer.writeSampleData(muxTrackIdx, buffer, bufferInfo)
                        totalBytesWritten += sampleSize
                        extractor.advance()
                    }
                    mediaMuxer.stop()
                    mediaMuxer.release()
                    muxer = null

                    if (outAudioFile.exists() && outAudioFile.length() > 1024L) {
                        return Result.success(outAudioFile)
                    }
                }
            }

            // Fallback: copy video stream directly if under 24 MB (Groq Whisper supports .mp4/.webm)
            val fallbackFile = File(outDir, "caption_video_${System.currentTimeMillis()}.mp4")
            context.contentResolver.openInputStream(videoUri)?.use { input ->
                val buffer = ByteArray(64 * 1024)
                var copied = 0L
                fallbackFile.outputStream().use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        if (copied + read > MAX_WHISPER_BYTES) {
                            return Result.failure(
                                IllegalStateException("Selected video audio track exceeds Groq Whisper's 25 MB limit.")
                            )
                        }
                        output.write(buffer, 0, read)
                        copied += read
                    }
                }
            }
            if (fallbackFile.exists() && fallbackFile.length() > 0L) {
                Result.success(fallbackFile)
            } else {
                Result.failure(IllegalStateException("No audio track found in the selected video."))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Audio extraction failed", e)
            Result.failure(e)
        } finally {
            try {
                muxer?.release()
            } catch (_: Exception) {
            }
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }
}
