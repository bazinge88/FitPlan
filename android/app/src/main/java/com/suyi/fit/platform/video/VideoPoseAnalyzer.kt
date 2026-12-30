package com.suyi.fit.platform.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.Landmark
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.suyi.fit.domain.RepObservation
import com.suyi.fit.domain.SetVideoAnalyzer
import com.suyi.fit.domain.video.ExercisePattern
import com.suyi.fit.domain.video.MotionAnalysisReport
import com.suyi.fit.domain.video.MultiPoseFrame
import com.suyi.fit.domain.video.PoseFrame
import com.suyi.fit.domain.video.PoseJoint
import com.suyi.fit.domain.video.PoseMotionAnalyzer
import com.suyi.fit.domain.video.PosePoint
import com.suyi.fit.domain.video.PrimarySubjectSelector
import com.suyi.fit.domain.video.SubjectSelectionResult
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DetailedVideoAnalysis(
    val report: MotionAnalysisReport,
    val frames: List<PoseFrame>,
    val multiFrames: List<MultiPoseFrame> = emptyList(),
    val subjectSelection: SubjectSelectionResult? = null,
    val durationMs: Long,
    val analyzedFps: Double
)

/**
 * 端侧离线视频动作分析器（v2 高速硬件流水线 + 3D 关键点）：
 * - 硬件顺序解码（HardwareVideoFrameDecoder: MediaExtractor + MediaCodec + GLES20 直接缩放到 <=448px）
 *   取代 MediaMetadataRetriever.OPTION_CLOSEST 随机回跳抽帧，单遍解码提速数十倍；解码不可用时自动平滑回退；
 * - 生产者-消费者并发流水线：硬件解码与 MediaPipe 推理并行推进，配合 Bitmap 池消除逐帧内存抖动；
 * - 极速 16×16 亮度差分静止帧门控：群聚组 15 秒组内歇息或静止站立期间自动复用上一帧关键点（保留 450ms 心跳）；
 * - 同时提取 2D 归一化坐标（骨架叠加）与 3D 世界坐标 worldLandmarks（视角无关真实 3D 关节角）；
 * - 返回完整 multiFrames 供 ViewModel 缓存，用户切换动作分析模式时 <2ms 瞬时重算，无需二次解码视频。
 */
class VideoPoseAnalyzer(private val context: Context) : SetVideoAnalyzer {

    private data class DecodedFrame(
        val timestampMs: Long,
        val bitmap: Bitmap,
        val progress: Float
    )

    override suspend fun analyze(exerciseId: String, localVideoUri: String): List<RepObservation> =
        analyzeDetailed(
            exerciseId = exerciseId,
            exerciseName = exerciseId,
            localVideoUri = localVideoUri,
            patternOverride = null,
            onProgress = {}
        ).report.reps.map { it.toRepObservation() }

    /** 切换动作模式或手动锁定候选主体时，直接复用已提取的多人关键点，毫秒级重算报告与主体轨迹。 */
    suspend fun reanalyzeMultiFrames(
        pattern: ExercisePattern,
        multiFrames: List<MultiPoseFrame>,
        durationMs: Long,
        analyzedFps: Double,
        lockedTrackId: Int? = null,
        startFromMs: Long = 0L
    ): DetailedVideoAnalysis = withContext(Dispatchers.Default) {
        val selection = PrimarySubjectSelector.selectPrimary(pattern, multiFrames, lockedTrackId = lockedTrackId)
        val report = PoseMotionAnalyzer.analyze(pattern, selection.frames.dropWhile { it.timestampMs < startFromMs })
        DetailedVideoAnalysis(
            report = report,
            frames = selection.frames,
            multiFrames = multiFrames,
            subjectSelection = selection,
            durationMs = durationMs,
            analyzedFps = analyzedFps
        )
    }

    suspend fun analyzeDetailed(
        exerciseId: String,
        exerciseName: String,
        localVideoUri: String,
        patternOverride: ExercisePattern? = null,
        onProgress: (Float) -> Unit = {}
    ): DetailedVideoAnalysis = withContext(Dispatchers.Default) {
        val pattern = patternOverride ?: ExercisePattern.infer(exerciseId, exerciseName)
        val uri = Uri.parse(localVideoUri)

        // 并行初始化 PoseLandmarker，与硬件解码启动耗时重叠
        val landmarkerRef = AtomicReference<PoseLandmarker?>(null)
        val landmarkerDeferred = async(Dispatchers.Default) {
            createLandmarker().also { created ->
                if (!landmarkerRef.compareAndSet(null, created)) {
                    runCatching { created.close() }
                }
            }
        }
        val bitmapPool = ArrayBlockingQueue<Bitmap>(BITMAP_POOL_CAPACITY)
        val frameChannel = Channel<DecodedFrame>(capacity = PIPELINE_BUFFER_CAPACITY)
        val multiFrames = mutableListOf<MultiPoseFrame>()
        var decodedDurationMs = 5_000L
        var decodedStepMs = MIN_STEP_MS

        try {
            coroutineScope {
                val producer = launch(Dispatchers.IO) {
                    try {
                        val hwStats = runCatching {
                            HardwareVideoFrameDecoder.decodeSequential(
                                context = context,
                                uri = uri,
                                maxEdgePx = MAX_EDGE_PX,
                                minStepMs = MIN_STEP_MS,
                                maxSamples = MAX_SAMPLES,
                                shouldContinue = { isActive },
                                borrowBitmap = { w, h -> borrowFromPool(bitmapPool, w, h) },
                                onFrame = { tsMs, bmp, progress ->
                                    val sent = frameChannel.trySend(DecodedFrame(tsMs, bmp, progress))
                                    if (!sent.isSuccess) {
                                        try {
                                            kotlinx.coroutines.runBlocking {
                                                frameChannel.send(DecodedFrame(tsMs, bmp, progress))
                                            }
                                        } catch (_: Throwable) {
                                            returnToPool(bitmapPool, bmp)
                                        }
                                    }
                                }
                            )
                        }.getOrNull()

                        if (!isActive) return@launch

                        if (hwStats != null && hwStats.decodedFrameCount > 0) {
                            decodedDurationMs = hwStats.durationMs
                            decodedStepMs = hwStats.stepMs
                        } else {
                            // 硬件解码/EGL 在个别虚拟设备或特殊编码格式下失败时，无缝回退至 MediaMetadataRetriever
                            val fbStats = decodeWithRetrieverFallback(
                                uri = uri,
                                shouldContinue = { isActive },
                                onFrame = { tsMs, bmp, progress ->
                                    frameChannel.send(DecodedFrame(tsMs, bmp, progress))
                                }
                            )
                            decodedDurationMs = fbStats.first
                            decodedStepMs = fbStats.second
                        }
                    } finally {
                        frameChannel.close()
                    }
                }

                val activeLandmarker = landmarkerDeferred.await()
                // Reuse both grids and a scanline. Read 16 rows instead of 256 JNI pixel calls.
                var lastFingerprint: IntArray? = null
                var scratch = IntArray(FP_GRID * FP_GRID)
                val row = IntArray(MAX_EDGE_PX)
                var lastInferredMs = Long.MIN_VALUE
                var lastDecodedMs = -1L
                var settling = true
                var stablePairs = 0
                var lastDetectedPoses: List<Map<PoseJoint, PosePoint>> = emptyList()
                var lastVideoTsMs = -1L

                try {
                    for (item in frameChannel) {
                        coroutineContext.ensureActive()
                        try {
                            if (item.timestampMs <= lastDecodedMs) continue
                            lastDecodedMs = item.timestampMs
                            computeLumaFingerprint(item.bitmap, scratch, row)
                            // During setup a large simultaneous change in at least three corners
                            // is unlikely to be a limb. Retain original timestamps once steady.
                            val previous = lastFingerprint
                            if (settling && previous != null) {
                                if (cameraMoved(previous, scratch)) {
                                    multiFrames.clear()
                                    lastDetectedPoses = emptyList()
                                    stablePairs = 0
                                    lastFingerprint = scratch
                                    scratch = previous
                                    lastInferredMs = Long.MIN_VALUE
                                    onProgress(item.progress)
                                    continue
                                }
                                settling = ++stablePairs < 4
                            }
                            val canReuseStatic = lastInferredMs >= 0 && lastFingerprint?.let { isStatic(it, scratch) } == true &&
                                item.timestampMs - lastInferredMs < STATIC_HEARTBEAT_MS

                            val poses = if (canReuseStatic) {
                                lastDetectedPoses
                            } else {
                                // MediaPipe VIDEO 模式要求时间戳严格单调递增
                                val mpTsMs = max(item.timestampMs, lastVideoTsMs + 1L)
                                lastVideoTsMs = mpTsMs
                                val mpImage = BitmapImageBuilder(item.bitmap).build()
                                val result = try {
                                    activeLandmarker.detectForVideo(mpImage, mpTsMs)
                                } finally {
                                    mpImage.close()
                                }
                                val normLists = result.landmarks()
                                val worldLists = result.worldLandmarks()
                                val extracted = ArrayList<Map<PoseJoint, PosePoint>>(normLists.size)
                                for (pIdx in normLists.indices) {
                                    val world = worldLists.getOrNull(pIdx)
                                    val pts = extractPosePoints(normLists[pIdx], world, item.bitmap.width.toFloat() / item.bitmap.height)
                                    if (pts.isNotEmpty()) extracted += pts
                                }
                                val old = lastFingerprint
                                lastFingerprint = scratch
                                scratch = old ?: IntArray(FP_GRID * FP_GRID)
                                lastInferredMs = item.timestampMs
                                lastDetectedPoses = extracted
                                extracted
                            }

                            if (poses.isNotEmpty()) {
                                multiFrames += MultiPoseFrame(timestampMs = item.timestampMs, poses = poses)
                            }
                            onProgress(item.progress)
                        } finally {
                            returnToPool(bitmapPool, item.bitmap)
                        }
                    }
                } catch (t: Throwable) {
                    frameChannel.cancel()
                    throw t
                }
                producer.join()
            }

            onProgress(1f)
            val analyzedFps = 1000.0 / decodedStepMs.coerceAtLeast(1L).toDouble()
            val selection = PrimarySubjectSelector.selectPrimary(pattern, multiFrames)
            val report = PoseMotionAnalyzer.analyze(pattern, selection.frames)
            DetailedVideoAnalysis(
                report = report,
                frames = selection.frames,
                multiFrames = multiFrames,
                subjectSelection = selection,
                durationMs = decodedDurationMs,
                analyzedFps = analyzedFps
            )
        } catch (ce: CancellationException) {
            frameChannel.cancel()
            throw ce
        } finally {
            frameChannel.cancel()
            // 排空尚未被消费的 Bitmap 防止泄漏
            while (true) {
                val leftover = frameChannel.tryReceive().getOrNull() ?: break
                runCatching { leftover.bitmap.recycle() }
            }
            while (true) {
                val pooled = bitmapPool.poll() ?: break
                runCatching { pooled.recycle() }
            }
            landmarkerDeferred.cancel()
            runCatching { landmarkerRef.getAndSet(null)?.close() }
        }
    }

    private suspend fun decodeWithRetrieverFallback(
        uri: Uri,
        shouldContinue: () -> Boolean,
        onFrame: suspend (timestampMs: Long, bitmap: Bitmap, progress: Float) -> Unit
    ): Pair<Long, Long> {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(500L) ?: 5_000L
            val stepMs = max(MIN_STEP_MS, durationMs / MAX_SAMPLES.toLong())
            val totalSteps = ((durationMs / stepMs) + 1L).toInt().coerceAtLeast(1)

            var step = 0
            var tMs = 0L
            while (tMs <= durationMs && shouldContinue()) {
                val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        tMs * 1000L,
                        MediaMetadataRetriever.OPTION_CLOSEST,
                        MAX_EDGE_PX,
                        MAX_EDGE_PX
                    )
                } else {
                    retriever.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                }
                if (raw != null) {
                    val prepared = prepareArgbBitmap(raw, MAX_EDGE_PX)
                    if (prepared !== raw) raw.recycle()
                    step++
                    val progress = (step.toFloat() / totalSteps.toFloat()).coerceIn(0f, 0.99f)
                    onFrame(tMs, prepared, progress)
                } else {
                    step++
                }
                tMs += stepMs
            }
            return durationMs to stepMs
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun borrowFromPool(pool: ArrayBlockingQueue<Bitmap>, width: Int, height: Int): Bitmap {
        while (true) {
            val candidate = pool.poll() ?: break
            if (!candidate.isRecycled && candidate.width == width && candidate.height == height &&
                candidate.config == Bitmap.Config.ARGB_8888
            ) {
                return candidate
            }
            runCatching { candidate.recycle() }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    }

    private fun returnToPool(pool: ArrayBlockingQueue<Bitmap>, bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        if (!pool.offer(bitmap)) {
            runCatching { bitmap.recycle() }
        }
    }

    private fun computeLumaFingerprint(bitmap: Bitmap, out: IntArray, row: IntArray) {
        val w = bitmap.width
        val h = bitmap.height
        var idx = 0
        for (gy in 0 until FP_GRID) {
            val py = ((gy + 0.5f) * h / FP_GRID).toInt().coerceIn(0, h - 1)
            bitmap.getPixels(row, 0, w, 0, py, w, 1)
            for (gx in 0 until FP_GRID) {
                val px = ((gx + 0.5f) * w / FP_GRID).toInt().coerceIn(0, w - 1)
                val c = row[px]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                out[idx++] = (r * 77 + g * 150 + b * 29) shr 8
            }
        }
    }

    internal fun cameraMoved(a: IntArray, b: IntArray): Boolean {
        var corners = 0
        for (corner in 0..3) {
            val x = if (corner % 2 == 0) 0 else FP_GRID - 4
            val y = if (corner < 2) 0 else FP_GRID - 4
            var changed = 0
            for (dy in 0..3) for (dx in 0..3) {
                val idx = (y + dy) * FP_GRID + x + dx
                if (abs(a[idx] - b[idx]) >= 30) changed++
            }
            if (changed >= 8) corners++
        }
        return corners >= 3
    }

    // Small moving wrists can be invisible in the whole-frame mean. Compare to the last
    // inferred image (not the previous decoded image) so slow motion accumulates.
    internal fun isStatic(a: IntArray, b: IntArray): Boolean {
        var sum = 0
        var changed = 0
        for (i in a.indices) {
            val d = abs(a[i] - b[i])
            if (d >= 24 && ++changed >= 3) return false
            sum += d
        }
        return sum < a.size * STATIC_DIFF_THRESHOLD
    }

    private fun createLandmarker(): PoseLandmarker =
        try {
            buildLandmarker(Delegate.GPU)
        } catch (_: Throwable) {
            // 部分机型/驱动在后台线程初始化 OpenGL/GPU delegate 会失败，回退 CPU 保证离线分析可用
            buildLandmarker(Delegate.CPU)
        }

    private fun buildLandmarker(delegate: Delegate): PoseLandmarker {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(MODEL_ASSET_PATH)
            .setDelegate(delegate)
            .build()
        val options = PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.VIDEO)
            .setNumPoses(MAX_POSES)
            .setMinPoseDetectionConfidence(MIN_CONFIDENCE)
            .setMinPosePresenceConfidence(MIN_CONFIDENCE)
            .setMinTrackingConfidence(MIN_CONFIDENCE)
            .build()
        return PoseLandmarker.createFromOptions(context, options)
    }

    private fun extractPosePoints(
        landmarks: List<NormalizedLandmark>,
        worldLandmarks: List<Landmark>?,
        aspect: Float
    ): Map<PoseJoint, PosePoint> {
        val result = LinkedHashMap<PoseJoint, PosePoint>(LANDMARK_MAP.size)
        for ((index, joint) in LANDMARK_MAP) {
            if (index >= landmarks.size) continue
            val lm = landmarks[index]
            val vis = lm.visibility().orElse(null)
            val pres = lm.presence().orElse(null)
            val confidence = when {
                vis != null && pres != null -> min(vis, pres)
                vis != null -> vis
                pres != null -> pres
                else -> 0.5f
            }.coerceIn(0f, 1f)
            val wlm = worldLandmarks?.getOrNull(index)
            result[joint] = PosePoint(
                x = lm.x().coerceIn(0f, 1f),
                y = lm.y().coerceIn(0f, 1f),
                confidence = confidence,
                wx = wlm?.x() ?: Float.NaN,
                wy = wlm?.y() ?: Float.NaN,
                wz = wlm?.z() ?: Float.NaN,
                aspect = aspect
            )
        }
        return result
    }

    private fun prepareArgbBitmap(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val longest = max(w, h)
        val scaled = if (longest <= maxEdge) {
            bitmap
        } else {
            val ratio = maxEdge.toFloat() / longest.toFloat()
            val nw = (w * ratio).roundToInt().coerceAtLeast(1)
            val nh = (h * ratio).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, nw, nh, true)
        }
        if (scaled.config == Bitmap.Config.ARGB_8888) return scaled
        val argb = scaled.copy(Bitmap.Config.ARGB_8888, false)
        if (scaled !== bitmap) scaled.recycle()
        return argb
    }

    private companion object {
        const val MODEL_ASSET_PATH = "pose_landmarker_lite.task"
        // BlazePose 内部将 ROI 缩放到 256×256；448px 兼顾多人检测清晰度与 2.5x 像素吞吐提速
        const val MAX_EDGE_PX = 448
        const val MAX_POSES = 3
        const val MIN_CONFIDENCE = 0.45f
        const val MIN_STEP_MS = 100L
        const val MAX_SAMPLES = 300
        const val PIPELINE_BUFFER_CAPACITY = 3
        const val BITMAP_POOL_CAPACITY = 5
        const val FP_GRID = 16
        const val STATIC_DIFF_THRESHOLD = 2.4f
        const val STATIC_HEARTBEAT_MS = 450L

        val LANDMARK_MAP = listOf(
            0 to PoseJoint.NOSE,
            11 to PoseJoint.LEFT_SHOULDER,
            12 to PoseJoint.RIGHT_SHOULDER,
            13 to PoseJoint.LEFT_ELBOW,
            14 to PoseJoint.RIGHT_ELBOW,
            15 to PoseJoint.LEFT_WRIST,
            16 to PoseJoint.RIGHT_WRIST,
            23 to PoseJoint.LEFT_HIP,
            24 to PoseJoint.RIGHT_HIP,
            25 to PoseJoint.LEFT_KNEE,
            26 to PoseJoint.RIGHT_KNEE,
            27 to PoseJoint.LEFT_ANKLE,
            28 to PoseJoint.RIGHT_ANKLE,
            29 to PoseJoint.LEFT_HEEL,
            30 to PoseJoint.RIGHT_HEEL,
            31 to PoseJoint.LEFT_FOOT_INDEX,
            32 to PoseJoint.RIGHT_FOOT_INDEX
        )
    }
}
