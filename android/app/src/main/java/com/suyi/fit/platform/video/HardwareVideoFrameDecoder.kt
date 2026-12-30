package com.suyi.fit.platform.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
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
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 硬件顺序解码 + GPU 直接缩放抽帧器（MediaExtractor + MediaCodec + EGL/GLES20）：
 * - 单遍顺序硬件解码，彻底消除 MediaMetadataRetriever.OPTION_CLOSEST 每次抽帧回跳 I 帧重解整段 GOP 的几十倍开销；
 * - 非目标时间戳帧直接 `releaseOutputBuffer(index, false)` 零拷贝跳过；
 * - 目标帧直接通过 OpenGL ES OES 纹理缩放到 <= maxEdgePx 的小尺寸 PBuffer，并在顶点纹理坐标中完成 V 轴翻转，
 *   避免全高清 Bitmap 分配、CPU 缩放与行反转开销；
 * - 自动校验 OEM 解码器是否已将 KEY_ROTATION 写入 SurfaceTexture 变换矩阵，确保竖屏/横屏视频方向始终正确。
 */
internal object HardwareVideoFrameDecoder {

    data class DecodeStats(
        val durationMs: Long,
        val stepMs: Long,
        val decodedFrameCount: Int
    )

    fun decodeSequential(
        context: Context,
        uri: Uri,
        maxEdgePx: Int,
        minStepMs: Long,
        maxSamples: Int,
        shouldContinue: () -> Boolean,
        borrowBitmap: (width: Int, height: Int) -> Bitmap,
        onFrame: (timestampMs: Long, bitmap: Bitmap, progress: Float) -> Unit
    ): DecodeStats {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var eglSurface: EglOffscreenSurface? = null

        try {
            extractor.setDataSource(context, uri, null)
            val videoTrack = selectVideoTrack(extractor)
                ?: error("视频文件不包含可用视频轨")
            extractor.selectTrack(videoTrack)
            val format = extractor.getTrackFormat(videoTrack)
            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: error("视频格式缺少 MIME 类型")
            val codedW = format.getInteger(MediaFormat.KEY_WIDTH)
            val codedH = format.getInteger(MediaFormat.KEY_HEIGHT)
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                ((format.getInteger(MediaFormat.KEY_ROTATION) % 360) + 360) % 360
            } else {
                0
            }
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }
            val durationMs = if (durationUs > 0L) {
                (durationUs / 1000L).coerceAtLeast(500L)
            } else {
                probeDurationFallbackMs(context, uri)
            }
            val stepMs = max(minStepMs, durationMs / maxSamples.toLong())
            val stepUs = stepMs * 1000L

            val (displayW, displayH) = if (rotation == 90 || rotation == 270) {
                codedH to codedW
            } else {
                codedW to codedH
            }
            val scale = min(1f, maxEdgePx.toFloat() / max(displayW, displayH).coerceAtLeast(1).toFloat())
            val outW = (((displayW * scale).roundToInt().coerceAtLeast(16)) / 2) * 2
            val outH = (((displayH * scale).roundToInt().coerceAtLeast(16)) / 2) * 2

            val offscreen = EglOffscreenSurface(outW, outH, rotation)
            eglSurface = offscreen

            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, offscreen.surface, null, 0)
            decoder.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var nextTargetUs = 0L
            var decodedCount = 0
            var lastPtsMs = 0L
            var eosDrainRetries = 0

            while (!outputDone && shouldContinue()) {
                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                                decoder.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = decoder.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                when {
                    outIdx >= 0 -> {
                        val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val ptsUs = bufferInfo.presentationTimeUs.coerceAtLeast(0L)
                        val shouldRender = bufferInfo.size > 0 && ptsUs >= nextTargetUs

                        if (shouldRender) {
                            offscreen.prepareAwait()
                        }
                        decoder.releaseOutputBuffer(outIdx, shouldRender)

                        if (shouldRender && shouldContinue()) {
                            offscreen.awaitAndDraw()
                            val bitmap = borrowBitmap(outW, outH)
                            offscreen.copyToBitmap(bitmap)
                            val tsMs = ptsUs / 1000L
                            lastPtsMs = max(lastPtsMs, tsMs)
                            decodedCount++
                            val progress = (tsMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 0.99f)
                            onFrame(tsMs, bitmap, progress)
                            nextTargetUs = ptsUs + stepUs
                        }

                        if (isEos) outputDone = true
                    }
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (inputDone) {
                            eosDrainRetries++
                            if (eosDrainRetries > MAX_EOS_DRAIN_RETRIES) {
                                outputDone = true
                            } else {
                                Thread.sleep(2L)
                            }
                        }
                    }
                }
            }

            return DecodeStats(
                durationMs = max(durationMs, lastPtsMs.coerceAtLeast(500L)),
                stepMs = stepMs,
                decodedFrameCount = decodedCount
            )
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { eglSurface?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun selectVideoTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("video/")) return i
        }
        return null
    }

    private fun probeDurationFallbackMs(context: Context, uri: Uri): Long {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(500L) ?: 5_000L
        } catch (_: Throwable) {
            5_000L
        } finally {
            runCatching { mmr.release() }
        }
    }

    private class EglOffscreenSurface(
        private val width: Int,
        private val height: Int,
        private val rotationDeg: Int
    ) {
        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var textureId: Int = 0
        private var programId: Int = 0
        private var posHandle: Int = 0
        private var texHandle: Int = 0
        private var stMatrixHandle: Int = 0
        private var extraRotHandle: Int = 0

        private val stMatrix = FloatArray(16)
        private val extraRotMatrix = FloatArray(16)
        private val pixelBuffer: ByteBuffer = ByteBuffer.allocateDirect(width * height * 4)
            .order(ByteOrder.nativeOrder())

        private val callbackThread = HandlerThread("FitVideoEglFrame").apply { start() }
        private val frameLock = Object()
        private var frameAvailable = false

        val surfaceTexture: SurfaceTexture
        val surface: Surface

        init {
            setupEgl()
            setupGl()
            surfaceTexture = SurfaceTexture(textureId).apply {
                setOnFrameAvailableListener({
                    synchronized(frameLock) {
                        frameAvailable = true
                        frameLock.notifyAll()
                    }
                }, Handler(callbackThread.looper))
            }
            surface = Surface(surfaceTexture)
        }

        private fun setupEgl() {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "无法获取 EGLDisplay" }
            val version = IntArray(2)
            check(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) { "EGL 初始化失败" }

            val configAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            check(
                EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0) &&
                    numConfigs[0] > 0 && configs[0] != null
            ) { "未找到可用 EGLConfig" }

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            check(eglContext != EGL14.EGL_NO_CONTEXT) { "创建 EGLContext 失败" }

            val surfAttribs = intArrayOf(
                EGL14.EGL_WIDTH, width,
                EGL14.EGL_HEIGHT, height,
                EGL14.EGL_NONE
            )
            eglSurface = EGL14.eglCreatePbufferSurface(eglDisplay, configs[0], surfAttribs, 0)
            check(eglSurface != EGL14.EGL_NO_SURFACE) { "创建 EGLPbufferSurface 失败" }
            check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) { "eglMakeCurrent 失败" }
        }

        private fun setupGl() {
            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            textureId = textures[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
            val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
            programId = GLES20.glCreateProgram()
            GLES20.glAttachShader(programId, vs)
            GLES20.glAttachShader(programId, fs)
            GLES20.glLinkProgram(programId)
            val linkStatus = IntArray(1)
            GLES20.glGetProgramiv(programId, GLES20.GL_LINK_STATUS, linkStatus, 0)
            check(linkStatus[0] == GLES20.GL_TRUE) { "GLES Program 链接失败" }
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)

            posHandle = GLES20.glGetAttribLocation(programId, "aPosition")
            texHandle = GLES20.glGetAttribLocation(programId, "aTextureCoord")
            stMatrixHandle = GLES20.glGetUniformLocation(programId, "uSTMatrix")
            extraRotHandle = GLES20.glGetUniformLocation(programId, "uExtraRot")
            GLES20.glViewport(0, 0, width, height)
        }

        fun prepareAwait() {
            synchronized(frameLock) {
                frameAvailable = false
            }
        }

        fun awaitAndDraw() {
            synchronized(frameLock) {
                val deadline = System.currentTimeMillis() + FRAME_WAIT_TIMEOUT_MS
                while (!frameAvailable) {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0L) error("等待硬件解码帧超时")
                    frameLock.wait(remaining)
                }
                frameAvailable = false
            }

            surfaceTexture.updateTexImage()
            surfaceTexture.getTransformMatrix(stMatrix)
            computeExtraRotationIfNeeded(stMatrix, rotationDeg, extraRotMatrix)

            GLES20.glViewport(0, 0, width, height)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(programId)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)

            QUAD_VERTICES.position(0)
            GLES20.glVertexAttribPointer(posHandle, 2, GLES20.GL_FLOAT, false, 16, QUAD_VERTICES)
            GLES20.glEnableVertexAttribArray(posHandle)

            QUAD_VERTICES.position(2)
            GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 16, QUAD_VERTICES)
            GLES20.glEnableVertexAttribArray(texHandle)

            GLES20.glUniformMatrix4fv(stMatrixHandle, 1, false, stMatrix, 0)
            GLES20.glUniformMatrix4fv(extraRotHandle, 1, false, extraRotMatrix, 0)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glFinish()
        }

        fun copyToBitmap(target: Bitmap) {
            pixelBuffer.rewind()
            GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixelBuffer)
            pixelBuffer.rewind()
            target.copyPixelsFromBuffer(pixelBuffer)
        }

        fun release() {
            runCatching { surface.release() }
            runCatching { surfaceTexture.release() }
            runCatching { callbackThread.quitSafely() }
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                runCatching {
                    EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                }
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    runCatching { EGL14.eglDestroySurface(eglDisplay, eglSurface) }
                }
                if (eglContext != EGL14.EGL_NO_CONTEXT) {
                    runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
                }
                runCatching { EGL14.eglTerminate(eglDisplay) }
            }
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            eglSurface = EGL14.EGL_NO_SURFACE
        }

        private fun compileShader(type: Int, src: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, src)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            check(status[0] == GLES20.GL_TRUE) { "GLES Shader 编译失败" }
            return shader
        }
    }

    /**
     * 检测 MediaCodec 是否已在 SurfaceTexture 矩阵中应用旋转；
     * 若个别 OEM 机型未应用，则补充绕纹理中心 (0.5, 0.5) 的补偿旋转，防止横竖屏错向。
     */
    internal fun computeExtraRotationIfNeeded(stMatrix: FloatArray, rotationDeg: Int, out: FloatArray) {
        Matrix.setIdentityM(out, 0)
        val normalized = ((rotationDeg % 360) + 360) % 360
        if (normalized == 0) return

        val stRotated90Or270 = (abs(stMatrix[1]) + abs(stMatrix[4])) > 0.5f
        val needExtra = when (normalized) {
            90, 270 -> !stRotated90Or270
            180 -> stMatrix[0] > 0.5f
            else -> false
        }
        if (!needExtra) return

        Matrix.translateM(out, 0, 0.5f, 0.5f, 0f)
        Matrix.rotateM(out, 0, -normalized.toFloat(), 0f, 0f, 1f)
        Matrix.translateM(out, 0, -0.5f, -0.5f, 0f)
    }

    private const val TIMEOUT_US = 10_000L
    private const val FRAME_WAIT_TIMEOUT_MS = 2_500L
    private const val MAX_EOS_DRAIN_RETRIES = 250

    // 顶点 + 预翻转 V 纹理坐标，使 glReadPixels 直接按从上到下顺序输出给 Bitmap，零 CPU 行翻转
    private val QUAD_VERTICES: FloatBuffer = ByteBuffer.allocateDirect(4 * 4 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(
                floatArrayOf(
                    -1f, -1f, 0f, 1f,
                     1f, -1f, 1f, 1f,
                    -1f,  1f, 0f, 0f,
                     1f,  1f, 1f, 0f
                )
            )
            position(0)
        }

    private const val VERTEX_SHADER = """
        uniform mat4 uSTMatrix;
        uniform mat4 uExtraRot;
        attribute vec4 aPosition;
        attribute vec4 aTextureCoord;
        varying vec2 vTextureCoord;
        void main() {
            gl_Position = aPosition;
            vec4 tc = uExtraRot * aTextureCoord;
            vTextureCoord = (uSTMatrix * tc).xy;
        }
    """

    private const val FRAGMENT_SHADER = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        varying vec2 vTextureCoord;
        uniform samplerExternalOES sTexture;
        void main() {
            gl_FragColor = texture2D(sTexture, vTextureCoord);
        }
    """
}
