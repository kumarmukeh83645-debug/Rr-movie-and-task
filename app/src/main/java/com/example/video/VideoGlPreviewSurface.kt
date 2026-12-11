package com.example.video

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "VideoGlPreview"

/**
 * Lightweight GLES20 preview surface attached to TextureView's SurfaceTexture.
 * Renders hardware-decoded MediaPlayer video frames with live 4x5 ColorMatrix shaders
 * and center-crop scaling to match the chosen aspect ratio on all API 24-36 devices.
 */
class VideoGlPreviewRenderer(
    private val outputSurfaceTexture: SurfaceTexture,
    private var viewWidth: Int,
    private var viewHeight: Int,
    private val onDecoderSurfaceReady: (Surface) -> Unit,
) {
    private val glThread = HandlerThread("GlPreviewThread").apply { start() }
    private val glHandler = Handler(glThread.looper)
    private val released = AtomicBoolean(false)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var program = 0
    private var oesTexId = 0
    private var videoSurfaceTexture: SurfaceTexture? = null
    private var decoderSurface: Surface? = null

    private var glColorMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private var glColorOffset = floatArrayOf(0f, 0f, 0f, 0f)
    private val stMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private var videoWidth = 720
    private var videoHeight = 1280
    private var videoRotation = 0

    private val quadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_COORDS)
            position(0)
        }

    init {
        glHandler.post { setupGl() }
    }

    fun updateColorAdjustment(params: ColorAdjustmentParams) {
        val mat20 = VideoColorMatrixBuilder.buildColorMatrix20(params)
        val (glMat, glOff) = VideoColorMatrixBuilder.toGlMatrixAndOffset(mat20)
        glHandler.post {
            if (released.get()) return@post
            glColorMatrix = glMat
            glColorOffset = glOff
            drawCurrentFrame()
        }
    }

    fun updateVideoDimensions(width: Int, height: Int, rotationDeg: Int) {
        glHandler.post {
            videoWidth = width.coerceAtLeast(1)
            videoHeight = height.coerceAtLeast(1)
            videoRotation = rotationDeg
            drawCurrentFrame()
        }
    }

    fun updateViewportSize(w: Int, h: Int) {
        glHandler.post {
            viewWidth = w.coerceAtLeast(1)
            viewHeight = h.coerceAtLeast(1)
            drawCurrentFrame()
        }
    }

    fun requestRedraw() {
        glHandler.post {
            if (!released.get()) drawCurrentFrame()
        }
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        glHandler.post {
            try { decoderSurface?.release() } catch (_: Exception) {}
            try { videoSurfaceTexture?.release() } catch (_: Exception) {}
            if (oesTexId != 0) GLES20.glDeleteTextures(1, intArrayOf(oesTexId), 0)
            if (program != 0) GLES20.glDeleteProgram(program)
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
            }
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            eglSurface = EGL14.EGL_NO_SURFACE
            glThread.quitSafely()
        }
    }

    private fun setupGl() {
        try {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

            val attribList = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0)
            val eglConfig = configs[0] ?: throw IllegalStateException("No EGLConfig")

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
                outputSurfaceTexture,
                intArrayOf(EGL14.EGL_NONE),
                0,
            )
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)

            program = buildShaderProgram(VERTEX_SHADER, FRAGMENT_OES_SHADER)
            val texIds = IntArray(1)
            GLES20.glGenTextures(1, texIds, 0)
            oesTexId = texIds[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            val st = SurfaceTexture(oesTexId)
            st.setOnFrameAvailableListener({
                if (!released.get()) {
                    try {
                        st.updateTexImage()
                        st.getTransformMatrix(stMatrix)
                        drawCurrentFrame()
                    } catch (e: Exception) {
                        Log.w(TAG, "Frame update skipped", e)
                    }
                }
            }, glHandler)
            videoSurfaceTexture = st
            val surf = Surface(st)
            decoderSurface = surf
            onDecoderSurfaceReady(surf)
        } catch (e: Exception) {
            Log.e(TAG, "setupGl failed", e)
        }
    }

    private fun drawCurrentFrame() {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY || program == 0) return
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)

        GLES20.glViewport(0, 0, viewWidth.coerceAtLeast(1), viewHeight.coerceAtLeast(1))
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        GLES20.glUseProgram(program)

        val effectiveW = if (videoRotation % 180 != 0) videoHeight.toFloat() else videoWidth.toFloat()
        val effectiveH = if (videoRotation % 180 != 0) videoWidth.toFloat() else videoHeight.toFloat()
        val srcAspect = (effectiveW / effectiveH.coerceAtLeast(1f))
        val dstAspect = (viewWidth.toFloat() / viewHeight.coerceAtLeast(1).toFloat())

        // Center-crop scale so frame fills target Aspect Ratio container cleanly without stretching
        val mvp = FloatArray(16)
        Matrix.setIdentityM(mvp, 0)
        if (srcAspect > dstAspect) {
            Matrix.scaleM(mvp, 0, srcAspect / dstAspect, 1f, 1f)
        } else if (dstAspect > srcAspect) {
            Matrix.scaleM(mvp, 0, 1f, dstAspect / srcAspect, 1f)
        }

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
        GLES20.glUniformMatrix4fv(uColorMat, 1, false, glColorMatrix, 0)
        GLES20.glUniform4fv(uColorOff, 1, glColorOffset, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aTex)

        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    companion object {
        private val QUAD_COORDS = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f,
        )

        const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uMvpMatrix;
            uniform mat4 uStMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = uMvpMatrix * aPosition;
                vTexCoord = (uStMatrix * aTexCoord).xy;
            }
        """

        const val FRAGMENT_OES_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES sTexture;
            uniform mat4 uColorMatrix;
            uniform vec4 uColorOffset;
            varying vec2 vTexCoord;
            void main() {
                vec4 c = texture2D(sTexture, vTexCoord);
                vec4 outColor = clamp(uColorMatrix * c + uColorOffset, 0.0, 1.0);
                gl_FragColor = vec4(outColor.rgb, c.a);
            }
        """

        fun buildShaderProgram(vertexSrc: String, fragmentSrc: String): Int {
            val v = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
            val f = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, v)
            GLES20.glAttachShader(p, f)
            GLES20.glLinkProgram(p)
            GLES20.glDeleteShader(v)
            GLES20.glDeleteShader(f)
            return p
        }

        private fun compileShader(type: Int, src: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, src)
            GLES20.glCompileShader(shader)
            return shader
        }
    }
}
