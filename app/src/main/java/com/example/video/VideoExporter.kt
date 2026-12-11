package com.example.video

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToLong

private const val TAG = "VideoExporter"

object VideoExporter {

    /**
     * Renders and exports a real edited MP4 video combining:
     * - Kept/split/trimmed timeline segments in order
     * - Target aspect ratio (9:16, 16:9, 1:1)
     * - 4x5 ColorMatrix filter + Brightness + Contrast + Saturation shader
     * - Speed multiplier (0.5x - 2.0x)
     * - Burned-in animated word-by-word captions rendered via CaptionCanvasRenderer
     * - Mixed dual-track AAC audio (Original Video Audio + Attached AI/Cloned Voice)
     * Reports genuine frame/pipeline progress (0f..1f) and saves to Movies/VoxStudio.
     */
    suspend fun exportEditedVideo(
        context: Context,
        sourceVideoUri: Uri,
        sourceMeta: VideoSourceMetadata,
        timeline: VideoTimelineState,
        aspectRatio: VideoAspectRatio,
        colorAdjustment: ColorAdjustmentParams,
        captions: List<CaptionLine>,
        captionStyle: CaptionStyleConfig,
        audioMix: AudioMixConfig,
        attachedVoiceFile: File?,
        onProgress: (Float, String) -> Unit,
    ): Result<Pair<String, File>> = withContext(Dispatchers.Default) {
        val workDir = File(context.cacheDir, "video_export_tmp").apply {
            if (!exists()) mkdirs()
            listFiles()?.forEach { it.delete() }
        }
        val videoOnlyFile = File(workDir, "video_track_${System.currentTimeMillis()}.mp4")
        val audioOnlyFile = File(workDir, "audio_track_${System.currentTimeMillis()}.m4a")
        val finalLocalFile = File(context.filesDir, "exports/voxstudio_video_${System.currentTimeMillis()}.mp4").apply {
            parentFile?.mkdirs()
        }

        try {
            onProgress(0.02f, "Preparing video encoder...")

            val videoRes = transcodeFilteredCaptionedVideoTrack(
                context = context,
                sourceUri = sourceVideoUri,
                sourceMeta = sourceMeta,
                timeline = timeline,
                aspectRatio = aspectRatio,
                colorAdjustment = colorAdjustment,
                captions = captions,
                captionStyle = captionStyle,
                destVideoMp4 = videoOnlyFile,
                onProgress = { videoFrac ->
                    onProgress(0.02f + videoFrac * 0.78f, "Rendering video & captions (${(videoFrac * 100).toInt()}%)...")
                },
            )
            videoRes.getOrElse { return@withContext Result.failure(it) }

            onProgress(0.81f, "Mixing video & voice audio tracks...")
            val mixedPcm = VideoAudioMixer.buildMixedTimelineAudio44k(
                context = context,
                videoUri = sourceVideoUri,
                timeline = timeline,
                audioMix = audioMix,
                attachedVoiceFile = attachedVoiceFile,
            )

            var hasAudioTrack = false
            if (mixedPcm != null && mixedPcm.isNotEmpty()) {
                val aacRes = VideoAudioMixer.encodeFloatsToM4a(
                    floats = mixedPcm,
                    destM4aFile = audioOnlyFile,
                    onProgress = { aFrac ->
                        onProgress(0.82f + aFrac * 0.12f, "Encoding mixed audio (${(aFrac * 100).toInt()}%)...")
                    },
                )
                hasAudioTrack = aacRes.isSuccess && audioOnlyFile.exists() && audioOnlyFile.length() > 128L
            }

            onProgress(0.95f, "Finalizing MP4 container...")
            if (hasAudioTrack) {
                muxVideoAndAudio(videoOnlyFile, audioOnlyFile, finalLocalFile)
            } else {
                videoOnlyFile.copyTo(finalLocalFile, overwrite = true)
            }

            onProgress(0.98f, "Saving to Gallery (Movies/VoxStudio)...")
            val savedDisplayName = saveMp4ToDeviceMovies(context, finalLocalFile)
            onProgress(1.0f, "Export complete!")
            Result.success(savedDisplayName to finalLocalFile)
        } catch (e: Exception) {
            Log.e(TAG, "Video export failed", e)
            Result.failure(e)
        } finally {
            try { videoOnlyFile.delete() } catch (_: Exception) {}
            try { audioOnlyFile.delete() } catch (_: Exception) {}
        }
    }

    private suspend fun transcodeFilteredCaptionedVideoTrack(
        context: Context,
        sourceUri: Uri,
        sourceMeta: VideoSourceMetadata,
        timeline: VideoTimelineState,
        aspectRatio: VideoAspectRatio,
        colorAdjustment: ColorAdjustmentParams,
        captions: List<CaptionLine>,
        captionStyle: CaptionStyleConfig,
        destVideoMp4: File,
        onProgress: (Float) -> Unit,
    ): Result<File> {
        val outW = aspectRatio.exportWidth
        val outH = aspectRatio.exportHeight
        val totalTimelineMs = timeline.totalTimelineDurationMs.coerceAtLeast(300L)
        val totalKeptSourceMs = timeline.totalKeptSourceMs.coerceAtLeast(300L)

        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null

        var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        var encoderInputSurface: Surface? = null
        var decoderSurfaceTexture: SurfaceTexture? = null
        var decoderSurface: Surface? = null
        val frameSyncThread = HandlerThread("ExportFrameSync").apply { start() }

        val captionBitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val captionCanvas = Canvas(captionBitmap)
        val typefaceCache = mutableMapOf<Int, Typeface?>()

        return try {
            val pfd = context.contentResolver.openFileDescriptor(sourceUri, "r")
                ?: return Result.failure(IllegalStateException("Unable to open video file for export."))

            pfd.use { fd ->
                extractor.setDataSource(fd.fileDescriptor)
                var videoTrackIdx = -1
                var inputFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("video/")) {
                        videoTrackIdx = i
                        inputFormat = fmt
                        break
                    }
                }
                if (videoTrackIdx < 0 || inputFormat == null) {
                    return Result.failure(IllegalStateException("No video track found inside file."))
                }
                val inputMime = inputFormat.getString(MediaFormat.KEY_MIME)
                    ?: return Result.failure(IllegalStateException("Unsupported video codec."))
                extractor.selectTrack(videoTrackIdx)

                val srcFps = if (inputFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    inputFormat.getInteger(MediaFormat.KEY_FRAME_RATE).coerceIn(15, 60)
                } else 30

                val encFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, 4_500_000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, srcFps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                    configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    encoderInputSurface = createInputSurface()
                    start()
                }

                // Setup EGL14 offscreen context attached to H.264 encoder surface
                eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                val eglVer = IntArray(2)
                EGL14.eglInitialize(eglDisplay, eglVer, 0, eglVer, 1)
                val configAttrib = intArrayOf(
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    0x3142, 1, // EGL_RECORDABLE_ANDROID
                    EGL14.EGL_NONE,
                )
                val configs = arrayOfNulls<EGLConfig>(1)
                val numConfigs = IntArray(1)
                EGL14.eglChooseConfig(eglDisplay, configAttrib, 0, configs, 0, 1, numConfigs, 0)
                val eglConfig = configs[0] ?: return Result.failure(IllegalStateException("Unable to configure OpenGL video exporter."))

                eglContext = EGL14.eglCreateContext(
                    eglDisplay,
                    eglConfig,
                    EGL14.EGL_NO_CONTEXT,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                    0,
                )
                eglSurface = EGL14.eglCreateWindowSurface(
                    eglDisplay,
                    eglConfig,
                    encoderInputSurface,
                    intArrayOf(EGL14.EGL_NONE),
                    0,
                )
                EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)

                // Compile OES filter shader + 2D caption overlay shader
                val oesProgram = VideoGlPreviewRenderer.buildShaderProgram(
                    VideoGlPreviewRenderer.VERTEX_SHADER,
                    VideoGlPreviewRenderer.FRAGMENT_OES_SHADER,
                )
                val overlayProgram = VideoGlPreviewRenderer.buildShaderProgram(
                    OVERLAY_VERTEX_SHADER,
                    OVERLAY_FRAGMENT_SHADER,
                )

                val texIds = IntArray(2)
                GLES20.glGenTextures(2, texIds, 0)
                val oesTex = texIds[0]
                val captionTex = texIds[1]

                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, captionTex)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

                val frameLock = ReentrantLock()
                val frameCond = frameLock.newCondition()
                var frameAvailable = false

                val st = SurfaceTexture(oesTex)
                st.setOnFrameAvailableListener({
                    frameLock.withLock {
                        frameAvailable = true
                        frameCond.signalAll()
                    }
                }, Handler(frameSyncThread.looper))
                decoderSurfaceTexture = st
                decoderSurface = Surface(st)

                decoder = MediaCodec.createDecoderByType(inputMime).apply {
                    configure(inputFormat, decoderSurface, null, 0)
                    start()
                }

                muxer = MediaMuxer(destVideoMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                var muxTrackIdx = -1
                var muxerStarted = false

                val colorMat20 = VideoColorMatrixBuilder.buildColorMatrix20(colorAdjustment)
                val (glColorMat, glColorOff) = VideoColorMatrixBuilder.toGlMatrixAndOffset(colorMat20)
                val quadBuffer = ByteBuffer.allocateDirect(QUAD_EXPORT.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                    put(QUAD_EXPORT)
                    position(0)
                }

                val effectiveSrcW = if (sourceMeta.rotationDegrees % 180 != 0) sourceMeta.height.toFloat() else sourceMeta.width.toFloat()
                val effectiveSrcH = if (sourceMeta.rotationDegrees % 180 != 0) sourceMeta.width.toFloat() else sourceMeta.height.toFloat()
                val srcAspect = effectiveSrcW / effectiveSrcH.coerceAtLeast(1f)
                val dstAspect = outW.toFloat() / outH.toFloat()
                val mvp = FloatArray(16).apply {
                    Matrix.setIdentityM(this, 0)
                    if (srcAspect > dstAspect) {
                        Matrix.scaleM(this, 0, srcAspect / dstAspect, 1f, 1f)
                    } else if (dstAspect > srcAspect) {
                        Matrix.scaleM(this, 0, 1f, dstAspect / srcAspect, 1f)
                    }
                }
                val stMatrix = FloatArray(16)

                val decInfo = MediaCodec.BufferInfo()
                val encInfo = MediaCodec.BufferInfo()

                var accumulatedSourceMs = 0L
                var lastOutPtsUs = -1L

                for (seg in timeline.segments) {
                    coroutineContext.ensureActive()
                    extractor.seekTo((seg.sourceStartMs * 1000L).coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    decoder.flush()

                    var segInputDone = false
                    var segOutputDone = false
                    var idleCycles = 0
                    val segStartUs = seg.sourceStartMs * 1000L
                    val segEndUs = seg.sourceEndMs * 1000L

                    while (!segOutputDone && idleCycles < 800) {
                        coroutineContext.ensureActive()
                        if (!segInputDone) {
                            val inIdx = decoder.dequeueInputBuffer(8_000L)
                            if (inIdx >= 0) {
                                val inBuf = decoder.getInputBuffer(inIdx)!!
                                inBuf.clear()
                                val sampleTimeUs = extractor.sampleTime
                                val sampleSize = extractor.readSampleData(inBuf, 0)
                                if (sampleSize < 0 || sampleTimeUs > segEndUs + 200_000L) {
                                    decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    segInputDone = true
                                } else {
                                    decoder.queueInputBuffer(inIdx, 0, sampleSize, sampleTimeUs, 0)
                                    extractor.advance()
                                }
                            }
                        }

                        val outIdx = decoder.dequeueOutputBuffer(decInfo, 8_000L)
                        if (outIdx >= 0) {
                            idleCycles = 0
                            val ptsUs = decInfo.presentationTimeUs
                            val insideSegment = decInfo.size > 0 && ptsUs in segStartUs..segEndUs
                            decoder.releaseOutputBuffer(outIdx, insideSegment)

                            if (insideSegment) {
                                val gotFrame = frameLock.withLock {
                                    if (!frameAvailable) {
                                        frameCond.await(500, TimeUnit.MILLISECONDS)
                                    }
                                    val ok = frameAvailable
                                    frameAvailable = false
                                    ok
                                }
                                if (gotFrame) {
                                    st.updateTexImage()
                                    st.getTransformMatrix(stMatrix)

                                    val localSourceMs = (ptsUs / 1000L) - seg.sourceStartMs
                                    val timelineSourceMs = accumulatedSourceMs + localSourceMs
                                    val outTimelineMs = (timelineSourceMs / timeline.speed).roundToLong()
                                    var outPtsUs = outTimelineMs * 1000L
                                    if (outPtsUs <= lastOutPtsUs) {
                                        outPtsUs = lastOutPtsUs + 1000L
                                    }
                                    lastOutPtsUs = outPtsUs

                                    // 1. Render filtered video frame
                                    GLES20.glViewport(0, 0, outW, outH)
                                    GLES20.glClearColor(0f, 0f, 0f, 1f)
                                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

                                    GLES20.glUseProgram(oesProgram)
                                    drawTexturedQuad(
                                        program = oesProgram,
                                        quadBuffer = quadBuffer,
                                        mvp = mvp,
                                        stMatrix = stMatrix,
                                        glColorMat = glColorMat,
                                        glColorOff = glColorOff,
                                        texTarget = GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                                        texId = oesTex,
                                    )

                                    // 2. Render active animated caption overlay if captions present
                                    if (captions.isNotEmpty()) {
                                        captionCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                                        CaptionCanvasRenderer.drawCaptionOnCanvas(
                                            context = context,
                                            canvas = captionCanvas,
                                            canvasWidth = outW,
                                            canvasHeight = outH,
                                            timelineMs = outTimelineMs,
                                            lines = captions,
                                            style = captionStyle,
                                            typefaceCache = typefaceCache,
                                        )
                                        GLES20.glEnable(GLES20.GL_BLEND)
                                        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                                        GLES20.glUseProgram(overlayProgram)
                                        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                                        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, captionTex)
                                        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, captionBitmap, 0)
                                        drawOverlayQuad(overlayProgram, quadBuffer)
                                        GLES20.glDisable(GLES20.GL_BLEND)
                                    }

                                    EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, outPtsUs * 1000L)
                                    EGL14.eglSwapBuffers(eglDisplay, eglSurface)

                                    // Drain encoder incrementally
                                    val drainRes = drainVideoEncoder(
                                        encoder = encoder!!,
                                        muxer = muxer!!,
                                        encInfo = encInfo,
                                        endOfStream = false,
                                        currentTrackIdx = muxTrackIdx,
                                        isStarted = muxerStarted,
                                    )
                                    muxTrackIdx = drainRes.first
                                    muxerStarted = drainRes.second

                                    val frac = (timelineSourceMs.toFloat() / totalKeptSourceMs.toFloat()).coerceIn(0f, 0.98f)
                                    onProgress(frac)
                                }
                            }
                            if ((decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || ptsUs > segEndUs) {
                                segOutputDone = true
                            }
                        } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                            idleCycles++
                        }
                    }
                    accumulatedSourceMs += seg.sourceDurationMs
                }

                // Finish H.264 stream cleanly
                encoder!!.signalEndOfInputStream()
                drainVideoEncoder(
                    encoder = encoder!!,
                    muxer = muxer!!,
                    encInfo = encInfo,
                    endOfStream = true,
                    currentTrackIdx = muxTrackIdx,
                    isStarted = muxerStarted,
                )
            }

            if (!destVideoMp4.exists() || destVideoMp4.length() < 1024L) {
                Result.failure(IllegalStateException("Video encoding produced an empty file."))
            } else {
                onProgress(1f)
                Result.success(destVideoMp4)
            }
        } catch (e: Exception) {
            Log.e(TAG, "transcodeFilteredCaptionedVideoTrack failed", e)
            Result.failure(e)
        } finally {
            captionBitmap.recycle()
            try { decoder?.stop() } catch (_: Exception) {}
            try { decoder?.release() } catch (_: Exception) {}
            try { decoderSurface?.release() } catch (_: Exception) {}
            try { decoderSurfaceTexture?.release() } catch (_: Exception) {}
            try { encoder?.stop() } catch (_: Exception) {}
            try { encoder?.release() } catch (_: Exception) {}
            try { encoderInputSurface?.release() } catch (_: Exception) {}
            try { muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
            }
            frameSyncThread.quitSafely()
        }
    }

    private fun drainVideoEncoder(
        encoder: MediaCodec,
        muxer: MediaMuxer,
        encInfo: MediaCodec.BufferInfo,
        endOfStream: Boolean,
        currentTrackIdx: Int,
        isStarted: Boolean,
    ): Pair<Int, Boolean> {
        var trackIdx = currentTrackIdx
        var started = isStarted
        var tries = 0
        while (tries < 200) {
            val outIdx = encoder.dequeueOutputBuffer(encInfo, if (endOfStream) 10_000L else 0L)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) break
                    tries++
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!started) {
                        trackIdx = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        started = true
                    }
                }
                outIdx >= 0 -> {
                    val outBuf = encoder.getOutputBuffer(outIdx)
                    if (outBuf != null && encInfo.size > 0 && (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && started) {
                        outBuf.position(encInfo.offset)
                        outBuf.limit(encInfo.offset + encInfo.size)
                        muxer.writeSampleData(trackIdx, outBuf, encInfo)
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                    if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break
                    }
                }
            }
        }
        return trackIdx to started
    }

    private fun muxVideoAndAudio(videoMp4: File, audioM4a: File, destMp4: File) {
        val vExt = MediaExtractor()
        val aExt = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            vExt.setDataSource(videoMp4.absolutePath)
            aExt.setDataSource(audioM4a.absolutePath)
            vExt.selectTrack(0)
            aExt.selectTrack(0)

            muxer = MediaMuxer(destMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val vTrack = muxer.addTrack(vExt.getTrackFormat(0))
            val aTrack = muxer.addTrack(aExt.getTrackFormat(0))
            muxer.start()

            val buf = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()

            while (true) {
                val size = vExt.readSampleData(buf, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = vExt.sampleTime
                @Suppress("WrongConstant")
                info.flags = vExt.sampleFlags
                muxer.writeSampleData(vTrack, buf, info)
                vExt.advance()
            }

            while (true) {
                val size = aExt.readSampleData(buf, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = aExt.sampleTime
                @Suppress("WrongConstant")
                info.flags = aExt.sampleFlags
                muxer.writeSampleData(aTrack, buf, info)
                aExt.advance()
            }
        } finally {
            try { muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { vExt.release() } catch (_: Exception) {}
            try { aExt.release() } catch (_: Exception) {}
        }
    }

    private fun saveMp4ToDeviceMovies(context: Context, localMp4: File): String {
        val fileName = "VoxStudio_${System.currentTimeMillis()}.mp4"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/VoxStudio")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Unable to create MediaStore video entry.")
            resolver.openOutputStream(uri)?.use { out ->
                localMp4.inputStream().use { it.copyTo(out) }
            } ?: throw IllegalStateException("Unable to write exported video to Gallery.")
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return "Movies/VoxStudio/$fileName"
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "VoxStudio").apply {
                if (!exists()) mkdirs()
            }
            val dest = File(dir, fileName)
            localMp4.copyTo(dest, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("video/mp4"), null)
            return dest.name
        }
    }

    private fun drawTexturedQuad(
        program: Int,
        quadBuffer: java.nio.FloatBuffer,
        mvp: FloatArray,
        stMatrix: FloatArray,
        glColorMat: FloatArray,
        glColorOff: FloatArray,
        texTarget: Int,
        texId: Int,
    ) {
        val aPos = GLES20.glGetAttribLocation(program, "aPosition")
        val aTex = GLES20.glGetAttribLocation(program, "aTexCoord")
        val uMvp = GLES20.glGetUniformLocation(program, "uMvpMatrix")
        val uSt = GLES20.glGetUniformLocation(program, "uStMatrix")
        val uColorMat = GLES20.glGetUniformLocation(program, "uColorMatrix")
        val uColorOff = GLES20.glGetUniformLocation(program, "uColorOffset")

        quadBuffer.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quadBuffer)
        quadBuffer.position(2)
        GLES20.glEnableVertexAttribArray(aTex)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 16, quadBuffer)

        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(uSt, 1, false, stMatrix, 0)
        GLES20.glUniformMatrix4fv(uColorMat, 1, false, glColorMat, 0)
        GLES20.glUniform4fv(uColorOff, 1, glColorOff, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(texTarget, texId)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aTex)
    }

    private fun drawOverlayQuad(program: Int, quadBuffer: java.nio.FloatBuffer) {
        val aPos = GLES20.glGetAttribLocation(program, "aPosition")
        val aTex = GLES20.glGetAttribLocation(program, "aTexCoord")

        quadBuffer.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quadBuffer)
        quadBuffer.position(2)
        GLES20.glEnableVertexAttribArray(aTex)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 16, quadBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aTex)
    }

    private val QUAD_EXPORT = floatArrayOf(
        -1f, -1f, 0f, 0f,
        1f, -1f, 1f, 0f,
        -1f, 1f, 0f, 1f,
        1f, 1f, 1f, 1f,
    )

    private const val OVERLAY_VERTEX_SHADER = """
        attribute vec4 aPosition;
        attribute vec2 aTexCoord;
        varying vec2 vTexCoord;
        void main() {
            gl_Position = aPosition;
            vTexCoord = vec2(aTexCoord.x, 1.0 - aTexCoord.y);
        }
    """

    private const val OVERLAY_FRAGMENT_SHADER = """
        precision mediump float;
        uniform sampler2D sTexture;
        varying vec2 vTexCoord;
        void main() {
            gl_FragColor = texture2D(sTexture, vTexCoord);
        }
    """
}
