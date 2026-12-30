package com.suyi.fit.domain.video

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class MultiPoseFrame(
    val timestampMs: Long,
    val poses: List<Map<PoseJoint, PosePoint>>
)

data class NormBox(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double
) {
    val width: Double get() = max(0.0, right - left)
    val height: Double get() = max(0.0, bottom - top)
    val area: Double get() = width * height
    val cx: Double get() = (left + right) * 0.5
    val cy: Double get() = (top + bottom) * 0.5
}

data class SubjectTrackSummary(
    val trackId: Int,
    val frameCount: Int,
    val medianArea: Double,
    val motionScore: Double,
    val coverageScore: Double,
    val centerScore: Double,
    val totalScore: Double,
    val isLikelyMirror: Boolean = false,
    val mirrorOfTrackId: Int? = null,
    val representativeBox: NormBox = NormBox(0.0, 0.0, 0.0, 0.0),
    val roleLabel: String = "候选主体"
)

data class TrackFrameSnapshot(
    val trackId: Int,
    val box: NormBox,
    val points: Map<PoseJoint, PosePoint>,
    val isLikelyMirror: Boolean = false
)

data class SubjectSelectionResult(
    val frames: List<PoseFrame>,
    val selectedTrackId: Int?,
    val candidateCount: Int,
    val tracks: List<SubjectTrackSummary>,
    val autoRecommendedTrackId: Int? = selectedTrackId,
    val isManualLock: Boolean = false,
    val frameSnapshots: List<Pair<Long, List<TrackFrameSnapshot>>> = emptyList()
)

/**
 * 高精度离线多人姿态追踪与主体目标锁定引擎（v3，纯 Kotlin，无 Android 依赖）：
 * 1. 恒速运动预测 + 匈牙利全局最优分配（防交叉穿行劫持轨迹）；
 * 2. 解剖比例指纹（优先 3D 世界坐标骨长比例，2D 回退）+ 关键点 OKS 连续性 + 尺度门控；
 * 3. 长遮断轨迹拼接（Fragment Stitching，最宽 4.0s 完全遮挡后重识别同一主体）；
 * 4. 健身房镜面反射抑制（结合尺度先验、动作强同步相关性与左右手性反转识别倒影）；
 * 5. 周期往复运动能量打分 + 穿行路人抑制，并支持手动强锁定与画面点击命中候选主体。
 */
object PrimarySubjectSelector {

    private const val MIN_POINT_CONF = 0.35f
    private const val MAX_TRACK_GAP_MS = 1_200L
    private const val MAX_STITCH_GAP_MS = 4_000L
    private const val MIN_MATCH_SIMILARITY = 0.28
    private const val MIN_IOU_FOR_MATCH = 0.16
    private const val FALLBACK_CENTER_IOU = 0.02
    private const val MIN_SCALE_RATIO = 0.56
    private const val MAX_PREDICT_DT_SEC = 0.45
    private const val MAX_VELOCITY_PER_SEC = 0.90

    fun selectPrimary(
        pattern: ExercisePattern,
        multiFrames: List<MultiPoseFrame>,
        lockedTrackId: Int? = null
    ): SubjectSelectionResult {
        if (multiFrames.isEmpty()) {
            return SubjectSelectionResult(emptyList(), null, 0, emptyList())
        }

        val sorted = if (isSorted(multiFrames)) multiFrames else multiFrames.sortedBy { it.timestampMs }
        val allTracks = mutableListOf<TrackState>()
        var nextTrackId = 1

        for (frame in sorted) {
            val detections = ArrayList<Detection>(frame.poses.size)
            for (pose in frame.poses) {
                buildDetection(frame.timestampMs, pose)?.let { detections += it }
            }
            if (detections.isEmpty()) continue

            val activeTracks = allTracks.filter { frame.timestampMs - it.lastTimestampMs <= MAX_TRACK_GAP_MS }
            val assignedDets = BooleanArray(detections.size)

            if (activeTracks.isNotEmpty()) {
                val simMatrix = Array(activeTracks.size) { DoubleArray(detections.size) { -1.0 } }
                for (tIdx in activeTracks.indices) {
                    val track = activeTracks[tIdx]
                    val dtSec = ((frame.timestampMs - track.lastTimestampMs).coerceAtLeast(0L) / 1000.0)
                        .coerceAtMost(MAX_PREDICT_DT_SEC)
                    val predCx = (track.lastCx + track.vx * dtSec).coerceIn(0.0, 1.0)
                    val predCy = (track.lastCy + track.vy * dtSec).coerceIn(0.0, 1.0)
                    val predBox = shiftBox(track.lastBox, predCx - track.lastCx, predCy - track.lastCy)

                    for (dIdx in detections.indices) {
                        val det = detections[dIdx]
                        val scaleRatio = min(track.lastScale, det.scale) / max(track.lastScale, det.scale).coerceAtLeast(1e-4)
                        if (scaleRatio < MIN_SCALE_RATIO) continue

                        val iou = max(boxIoU(track.lastBox, det.box), boxIoU(predBox, det.box))
                        val centerDist = min(
                            hypot(track.lastCx - det.cx, track.lastCy - det.cy),
                            hypot(predCx - det.cx, predCy - det.cy)
                        )
                        val scaleRef = max(0.24, max(track.lastScale, det.scale) * 1.15)
                        val centerSim = (1.0 - centerDist / scaleRef).coerceIn(0.0, 1.0)
                        val oksSim = keypointSimilarity(track.lastPoints, det.points, max(track.lastScale, det.scale))
                        val fpSim = fingerprintSimilarity(track.fingerprint, det.fingerprint)
                        val sim = 0.38 * iou + 0.24 * centerSim + 0.14 * scaleRatio + 0.14 * oksSim + 0.10 * fpSim
                        val distTol = max(0.12, max(track.lastScale, det.scale) * 0.48)
                        val valid = iou >= MIN_IOU_FOR_MATCH ||
                            (centerDist <= distTol && iou >= FALLBACK_CENTER_IOU) ||
                            sim >= MIN_MATCH_SIMILARITY
                        if (valid) {
                            simMatrix[tIdx][dIdx] = sim
                        }
                    }
                }

                val assignments = solveHungarianMax(simMatrix)
                for (tIdx in assignments.indices) {
                    val dIdx = assignments[tIdx]
                    if (dIdx >= 0 && simMatrix[tIdx][dIdx] >= 0.0) {
                        assignedDets[dIdx] = true
                        activeTracks[tIdx].append(detections[dIdx])
                    }
                }
            }

            for (dIdx in detections.indices) {
                if (assignedDets[dIdx]) continue
                val newTrack = TrackState(nextTrackId++)
                newTrack.append(detections[dIdx])
                allTracks += newTrack
            }
        }

        if (allTracks.isEmpty()) {
            return SubjectSelectionResult(emptyList(), null, 0, emptyList())
        }

        val stitchedTracks = stitchInterruptedTracks(allTracks)
        val totalFrames = sorted.size.coerceAtLeast(1)
        val rawStats = stitchedTracks.map { computeTrackStats(it, pattern, totalFrames) }
        val mirrorMap = detectMirrorTracks(rawStats)

        val maxArea = rawStats.maxOf { it.medianArea }.coerceAtLeast(1e-4)
        val maxAngleRange = max(45.0, rawStats.maxOf { it.angleRangeDeg })
        val maxDispStd = max(0.08, rawStats.maxOf { it.displacementStd })

        val provisional = rawStats.map { st ->
            val areaScore = (st.medianArea / maxArea).coerceIn(0.0, 1.0)
            val angleMotion = (st.angleRangeDeg / maxAngleRange).coerceIn(0.0, 1.0)
            val dispMotion = (st.displacementStd / maxDispStd).coerceIn(0.0, 1.0)
            val motionScore = (0.55 * angleMotion + 0.25 * dispMotion + 0.20 * st.periodicScore).coerceIn(0.0, 1.0)
            val coverageScore = st.coverageScore
            val centerScore = st.centerScore
            val mirrorOf = mirrorMap[st.track.id]
            val isMirror = mirrorOf != null

            val baseScore = 0.26 * areaScore + 0.34 * motionScore + 0.24 * coverageScore + 0.16 * centerScore
            val adjusted = (baseScore + 0.08 * st.periodicScore - st.passerbyPenalty).coerceIn(0.0, 1.2)
            val finalScore = if (isMirror) adjusted * 0.32 else adjusted

            SubjectTrackSummary(
                trackId = st.track.id,
                frameCount = st.track.observations.size,
                medianArea = st.medianArea,
                motionScore = motionScore,
                coverageScore = coverageScore,
                centerScore = centerScore,
                totalScore = finalScore,
                isLikelyMirror = isMirror,
                mirrorOfTrackId = mirrorOf,
                representativeBox = st.representativeBox,
                roleLabel = when {
                    isMirror -> "疑似镜像"
                    st.passerbyPenalty >= 0.18 -> "穿行路人"
                    else -> "候选主体"
                }
            )
        }.sortedByDescending { it.totalScore }

        val autoBestId = provisional.first().trackId
        val manualTrack = lockedTrackId?.let { id -> stitchedTracks.firstOrNull { it.id == id } }
        val selectedTrack = manualTrack ?: stitchedTracks.first { it.id == autoBestId }
        val isManual = manualTrack != null

        val summaries = provisional.map { s ->
            val label = when {
                s.trackId == selectedTrack.id && isManual -> "已手动锁定"
                s.trackId == autoBestId && !s.isLikelyMirror -> "推荐主体"
                else -> s.roleLabel
            }
            s.copy(roleLabel = label)
        }

        val frames = selectedTrack.observations.map { PoseFrame(it.timestampMs, it.points) }
        val frameSnapshots = buildFrameSnapshots(stitchedTracks, mirrorMap)

        return SubjectSelectionResult(
            frames = frames,
            selectedTrackId = selectedTrack.id,
            candidateCount = stitchedTracks.size,
            tracks = summaries,
            autoRecommendedTrackId = autoBestId,
            isManualLock = isManual,
            frameSnapshots = frameSnapshots
        )
    }

    /** 根据用户在视频归一化坐标 (normX, normY) 的点击，命中当前时刻最贴合的候选主体 TrackId。 */
    fun hitTestTrack(
        frameSnapshots: List<Pair<Long, List<TrackFrameSnapshot>>>,
        timestampMs: Long,
        normX: Double,
        normY: Double
    ): Int? {
        val candidates = findNearestSnapshots(frameSnapshots, timestampMs) ?: return null
        if (candidates.isEmpty()) return null
        val margin = 0.035
        val inside = candidates.filter { snap ->
            val b = snap.box
            normX in (b.left - margin)..(b.right + margin) &&
                normY in (b.top - margin)..(b.bottom + margin)
        }
        if (inside.isNotEmpty()) {
            // 若重叠框均命中，优先选中心更近且框更紧凑的目标
            return inside.minByOrNull { snap ->
                val dist = hypot(snap.box.cx - normX, snap.box.cy - normY)
                dist + snap.box.area * 0.25
            }?.trackId
        }
        // 稍微点偏时允许 12% 半径内吸附最近候选框
        val nearest = candidates.minByOrNull { hypot(it.box.cx - normX, it.box.cy - normY) }
        return nearest?.takeIf { hypot(it.box.cx - normX, it.box.cy - normY) <= 0.14 }?.trackId
    }

    /** O(log N) 获取当前回放时间戳的所有候选主体叠加框与骨架。 */
    fun findNearestSnapshots(
        frameSnapshots: List<Pair<Long, List<TrackFrameSnapshot>>>,
        targetMs: Long
    ): List<TrackFrameSnapshot>? {
        if (frameSnapshots.isEmpty()) return null
        if (targetMs < frameSnapshots.first().first - 450 || targetMs > frameSnapshots.last().first + 450) return null
        if (frameSnapshots.size == 1) return frameSnapshots[0].second
        var lo = 0
        var hi = frameSnapshots.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (frameSnapshots[mid].first < targetMs) lo = mid + 1 else hi = mid
        }
        if (lo == 0) return frameSnapshots[0].second
        val prev = frameSnapshots[lo - 1]
        val cur = frameSnapshots[lo]
        val nearest = if (abs(prev.first - targetMs) <= abs(cur.first - targetMs)) prev else cur
        return nearest.second.takeIf { abs(nearest.first - targetMs) <= 450 }
    }

    private fun buildFrameSnapshots(
        tracks: List<TrackState>,
        mirrorMap: Map<Int, Int>
    ): List<Pair<Long, List<TrackFrameSnapshot>>> {
        val byTime = LinkedHashMap<Long, MutableList<TrackFrameSnapshot>>()
        for (track in tracks) {
            val isMirror = mirrorMap.containsKey(track.id)
            for (obs in track.observations) {
                byTime.getOrPut(obs.timestampMs) { mutableListOf() } += TrackFrameSnapshot(
                    trackId = track.id,
                    box = obs.box,
                    points = obs.points,
                    isLikelyMirror = isMirror
                )
            }
        }
        return byTime.entries
            .sortedBy { it.key }
            .map { it.key to it.value }
    }

    /**
     * 镜面反射检测：
     * 健身房镜子中的倒影始终比真人更远（画面尺度/面积更小）且与真人保持高度时间同步；
     * 正面/斜角镜面还伴随左右关键点水平手性翻转（facingSign 相反）。
     */
    private fun detectMirrorTracks(stats: List<RawTrackStats>): Map<Int, Int> {
        if (stats.size < 2) return emptyMap()
        val mirrorOf = HashMap<Int, Int>()
        val ordered = stats.sortedByDescending { it.medianArea }

        for (i in ordered.indices) {
            val real = ordered[i]
            if (mirrorOf.containsKey(real.track.id)) continue
            if (real.track.observations.size < 6) continue

            for (j in i + 1 until ordered.size) {
                val cand = ordered[j]
                if (mirrorOf.containsKey(cand.track.id)) continue
                if (cand.track.observations.size < 6) continue
                if (cand.medianArea >= real.medianArea * 0.84) continue
                if (cand.medianScale >= real.medianScale * 0.90) continue

                val pairs = alignOverlappingObservations(real.track.observations, cand.track.observations)
                if (pairs.size < 6) continue

                val motionCorr = synchronizedMotionCorrelation(pairs)
                if (motionCorr < 0.72) continue

                var chiralityPairs = 0
                var chiralityFlipped = 0
                for ((a, b) in pairs) {
                    val fa = a.facingSign
                    val fb = b.facingSign
                    if (fa != null && fb != null && abs(fa) >= 0.08 && abs(fb) >= 0.08) {
                        chiralityPairs++
                        if (fa * fb < 0.0) chiralityFlipped++
                    }
                }
                val flipRatio = if (chiralityPairs >= 4) chiralityFlipped.toDouble() / chiralityPairs else 0.0

                val isFrontalMirror = chiralityPairs >= 4 && flipRatio >= 0.60 && motionCorr >= 0.72
                val isSideMirror = chiralityPairs < 4 &&
                    motionCorr >= 0.88 &&
                    cand.medianArea <= real.medianArea * 0.68 &&
                    cand.angleRangeDeg >= 18.0
                if (isFrontalMirror || isSideMirror) {
                    mirrorOf[cand.track.id] = real.track.id
                }
            }
        }
        return mirrorOf
    }

    private fun alignOverlappingObservations(
        a: List<Detection>,
        b: List<Detection>
    ): List<Pair<Detection, Detection>> {
        val out = ArrayList<Pair<Detection, Detection>>(min(a.size, b.size))
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            val dt = a[i].timestampMs - b[j].timestampMs
            when {
                abs(dt) <= 120L -> {
                    out += a[i] to b[j]
                    i++
                    j++
                }
                dt < 0L -> i++
                else -> j++
            }
        }
        return out
    }

    private fun synchronizedMotionCorrelation(pairs: List<Pair<Detection, Detection>>): Double {
        val n = pairs.size
        val yA = DoubleArray(n)
        val yB = DoubleArray(n)
        val sA = DoubleArray(n)
        val sB = DoubleArray(n)
        for (i in 0 until n) {
            val (a, b) = pairs[i]
            yA[i] = a.cy
            yB[i] = b.cy
            sA[i] = a.kinematicScalar
            sB[i] = b.kinematicScalar
        }
        val corrY = pearson(yA, yB)
        val corrS = pearson(sA, sB)
        return max(corrY ?: -1.0, corrS ?: -1.0)
    }

    private fun pearson(a: DoubleArray, b: DoubleArray): Double? {
        val n = a.size
        if (n < 5) return null
        var meanA = 0.0
        var meanB = 0.0
        for (i in 0 until n) {
            meanA += a[i]
            meanB += b[i]
        }
        meanA /= n
        meanB /= n
        var cov = 0.0
        var varA = 0.0
        var varB = 0.0
        for (i in 0 until n) {
            val da = a[i] - meanA
            val db = b[i] - meanB
            cov += da * db
            varA += da * da
            varB += db * db
        }
        val denom = sqrt(varA * varB)
        return if (denom < 1e-6) null else (cov / denom).coerceIn(-1.0, 1.0)
    }

    /** 将因短暂完全遮挡（1.2s–4.0s）断开但空间位置、尺度与解剖比例一致的非重叠轨迹重新拼接。 */
    private fun stitchInterruptedTracks(tracks: List<TrackState>): List<TrackState> {
        if (tracks.size < 2) return tracks
        val ordered = tracks.sortedBy { it.firstTimestampMs }.toMutableList()
        var mergedAny = true
        while (mergedAny) {
            mergedAny = false
            outer@ for (i in ordered.indices) {
                val a = ordered[i]
                var bestIdx = -1
                var bestScore = Double.NEGATIVE_INFINITY
                for (j in i + 1 until ordered.size) {
                    val b = ordered[j]
                    val gap = b.firstTimestampMs - a.lastTimestampMs
                    if (gap <= 0L || gap > MAX_STITCH_GAP_MS) continue
                    val firstB = b.observations.first()
                    val scaleRatio = min(a.lastScale, firstB.scale) / max(a.lastScale, firstB.scale).coerceAtLeast(1e-4)
                    if (scaleRatio < 0.68) continue
                    val dist = hypot(a.lastCx - firstB.cx, a.lastCy - firstB.cy)
                    val maxDist = max(0.16, max(a.lastScale, firstB.scale) * 0.68)
                    if (dist > maxDist) continue
                    val fpSim = fingerprintSimilarity(a.fingerprint, b.fingerprint)
                    if (fpSim < 0.45) continue
                    val score = scaleRatio * 0.6 + fpSim * 0.4 - dist / maxDist - (gap.toDouble() / MAX_STITCH_GAP_MS) * 0.18
                    if (score > bestScore) {
                        bestScore = score
                        bestIdx = j
                    }
                }
                if (bestIdx >= 0) {
                    val b = ordered.removeAt(bestIdx)
                    for (obs in b.observations) a.append(obs)
                    mergedAny = true
                    break@outer
                }
            }
        }
        return ordered
    }

    /**
     * 匈牙利（Kuhn-Munkres）最大权二分图匹配：
     * 输入 simMatrix[t][d]（-1 表示禁止匹配），返回每个 track 分配到的 detIdx（-1 表示未匹配）。
     */
    private fun solveHungarianMax(simMatrix: Array<DoubleArray>): IntArray {
        val rows = simMatrix.size
        val cols = simMatrix.firstOrNull()?.size ?: return IntArray(0)
        if (rows == 0 || cols == 0) return IntArray(rows) { -1 }

        val n = max(rows, cols)
        val cost = Array(n) { DoubleArray(n) { 10.0 } }
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val sim = simMatrix[r][c]
                cost[r][c] = if (sim >= 0.0) (1.5 - sim).coerceAtLeast(0.0) else 10.0
            }
        }

        val u = DoubleArray(n + 1)
        val v = DoubleArray(n + 1)
        val p = IntArray(n + 1)
        val way = IntArray(n + 1)

        for (i in 1..n) {
            p[0] = i
            var j0 = 0
            val minv = DoubleArray(n + 1) { Double.POSITIVE_INFINITY }
            val used = BooleanArray(n + 1)
            do {
                used[j0] = true
                val i0 = p[j0]
                var delta = Double.POSITIVE_INFINITY
                var j1 = 0
                for (j in 1..n) {
                    if (!used[j]) {
                        val cur = cost[i0 - 1][j - 1] - u[i0] - v[j]
                        if (cur < minv[j]) {
                            minv[j] = cur
                            way[j] = j0
                        }
                        if (minv[j] < delta) {
                            delta = minv[j]
                            j1 = j
                        }
                    }
                }
                for (j in 0..n) {
                    if (used[j]) {
                        u[p[j]] += delta
                        v[j] -= delta
                    } else {
                        minv[j] -= delta
                    }
                }
                j0 = j1
            } while (p[j0] != 0)
            do {
                val j1 = way[j0]
                p[j0] = p[j1]
                j0 = j1
            } while (j0 != 0)
        }

        val result = IntArray(rows) { -1 }
        for (j in 1..cols) {
            val r = p[j] - 1
            if (r in 0 until rows && simMatrix[r][j - 1] >= 0.0) {
                result[r] = j - 1
            }
        }
        return result
    }

    private fun shiftBox(box: NormBox, dx: Double, dy: Double): NormBox = NormBox(
        left = (box.left + dx).coerceIn(0.0, 1.0),
        top = (box.top + dy).coerceIn(0.0, 1.0),
        right = (box.right + dx).coerceIn(0.0, 1.0),
        bottom = (box.bottom + dy).coerceIn(0.0, 1.0)
    )

    private fun keypointSimilarity(
        a: Map<PoseJoint, PosePoint>,
        b: Map<PoseJoint, PosePoint>,
        scale: Double
    ): Double {
        val denom = max(0.08, scale * 0.6)
        var sum = 0.0
        var cnt = 0
        for ((joint, pa) in a) {
            if (pa.confidence < MIN_POINT_CONF) continue
            val pb = b[joint] ?: continue
            if (pb.confidence < MIN_POINT_CONF) continue
            val d = hypot((pa.x - pb.x).toDouble(), (pa.y - pb.y).toDouble()) / denom
            sum += (1.0 - d).coerceIn(0.0, 1.0)
            cnt++
        }
        return if (cnt >= 3) sum / cnt else 0.5
    }

    private fun isSorted(frames: List<MultiPoseFrame>): Boolean {
        for (i in 1 until frames.size) {
            if (frames[i].timestampMs < frames[i - 1].timestampMs) return false
        }
        return true
    }

    private data class BodyFingerprint(
        val shoulderToTorso: Double?,
        val hipToTorso: Double?,
        val upperArmToTorso: Double?,
        val forearmToTorso: Double?,
        val thighToTorso: Double?,
        val shinToTorso: Double?
    )

    private fun fingerprintSimilarity(a: BodyFingerprint, b: BodyFingerprint): Double {
        var sum = 0.0
        var cnt = 0
        fun compare(x: Double?, y: Double?) {
            if (x == null || y == null || x <= 1e-4 || y <= 1e-4) return
            sum += min(x, y) / max(x, y)
            cnt++
        }
        compare(a.shoulderToTorso, b.shoulderToTorso)
        compare(a.hipToTorso, b.hipToTorso)
        compare(a.upperArmToTorso, b.upperArmToTorso)
        compare(a.forearmToTorso, b.forearmToTorso)
        compare(a.thighToTorso, b.thighToTorso)
        compare(a.shinToTorso, b.shinToTorso)
        return if (cnt >= 2) (sum / cnt).coerceIn(0.0, 1.0) else 0.72
    }

    private fun blendFingerprint(old: BodyFingerprint, incoming: BodyFingerprint): BodyFingerprint {
        fun blend(a: Double?, b: Double?): Double? = when {
            a != null && b != null -> a * 0.8 + b * 0.2
            b != null -> b
            else -> a
        }
        return BodyFingerprint(
            shoulderToTorso = blend(old.shoulderToTorso, incoming.shoulderToTorso),
            hipToTorso = blend(old.hipToTorso, incoming.hipToTorso),
            upperArmToTorso = blend(old.upperArmToTorso, incoming.upperArmToTorso),
            forearmToTorso = blend(old.forearmToTorso, incoming.forearmToTorso),
            thighToTorso = blend(old.thighToTorso, incoming.thighToTorso),
            shinToTorso = blend(old.shinToTorso, incoming.shinToTorso)
        )
    }

    private data class Detection(
        val timestampMs: Long,
        val points: Map<PoseJoint, PosePoint>,
        val box: NormBox,
        val cx: Double,
        val cy: Double,
        val scale: Double,
        val coreConf: Double,
        val fingerprint: BodyFingerprint,
        val facingSign: Double?,
        val kinematicScalar: Double
    )

    private class TrackState(val id: Int) {
        val observations = mutableListOf<Detection>()
        var firstTimestampMs: Long = Long.MAX_VALUE
        var lastTimestampMs: Long = 0L
        var lastBox: NormBox = NormBox(0.0, 0.0, 0.0, 0.0)
        var lastPoints: Map<PoseJoint, PosePoint> = emptyMap()
        var lastCx: Double = 0.5
        var lastCy: Double = 0.5
        var lastScale: Double = 0.2
        var vx: Double = 0.0
        var vy: Double = 0.0
        var fingerprint: BodyFingerprint = BodyFingerprint(null, null, null, null, null, null)

        fun append(det: Detection) {
            if (observations.isEmpty()) {
                firstTimestampMs = det.timestampMs
                fingerprint = det.fingerprint
            } else {
                val dtMs = det.timestampMs - lastTimestampMs
                if (dtMs in 25L..800L) {
                    val dtSec = dtMs / 1000.0
                    val instVx = ((det.cx - lastCx) / dtSec).coerceIn(-MAX_VELOCITY_PER_SEC, MAX_VELOCITY_PER_SEC)
                    val instVy = ((det.cy - lastCy) / dtSec).coerceIn(-MAX_VELOCITY_PER_SEC, MAX_VELOCITY_PER_SEC)
                    vx = vx * 0.65 + instVx * 0.35
                    vy = vy * 0.65 + instVy * 0.35
                } else {
                    vx *= 0.4
                    vy *= 0.4
                }
                fingerprint = blendFingerprint(fingerprint, det.fingerprint)
            }
            observations += det
            lastTimestampMs = det.timestampMs
            lastBox = det.box
            lastPoints = det.points
            lastCx = det.cx
            lastCy = det.cy
            lastScale = det.scale
        }
    }

    private data class RawTrackStats(
        val track: TrackState,
        val medianArea: Double,
        val medianScale: Double,
        val angleRangeDeg: Double,
        val displacementStd: Double,
        val periodicScore: Double,
        val passerbyPenalty: Double,
        val coverageScore: Double,
        val centerScore: Double,
        val representativeBox: NormBox
    )

    private fun buildDetection(timestampMs: Long, points: Map<PoseJoint, PosePoint>): Detection? {
        if (points.size < 3) return null
        val confident = points.values.filter { it.confidence >= MIN_POINT_CONF }
        val boxSource = if (confident.size >= 3) confident else points.values
        var left = 1.0
        var top = 1.0
        var right = 0.0
        var bottom = 0.0
        var confSum = 0.0
        var count = 0
        for (p in boxSource) {
            val x = p.x.toDouble().coerceIn(0.0, 1.0)
            val y = p.y.toDouble().coerceIn(0.0, 1.0)
            if (x < left) left = x
            if (y < top) top = y
            if (x > right) right = x
            if (y > bottom) bottom = y
            confSum += p.confidence.toDouble()
            count++
        }
        val box = NormBox(left, top, right, bottom)
        if (right - left < 1e-3 && bottom - top < 1e-3) return null

        val cx = box.cx
        val cy = box.cy
        val boxSpan = max(box.width, box.height).coerceAtLeast(0.05)
        val torsoScale = computeTorsoScale(points)
        val scale = if (torsoScale != null) max(torsoScale, boxSpan * 0.5) else boxSpan
        val coreConf = (confSum / count.coerceAtLeast(1)).coerceIn(0.0, 1.0)
        val fp = computeBodyFingerprint(points)
        val facingSign = computeFacingSign(points, scale)
        val kinScalar = computeKinematicScalar(points, cy)
        return Detection(timestampMs, points, box, cx, cy, scale, coreConf, fp, facingSign, kinScalar)
    }

    private fun computeFacingSign(points: Map<PoseJoint, PosePoint>, scale: Double): Double? {
        val ls = points[PoseJoint.LEFT_SHOULDER]?.takeIf { it.confidence >= MIN_POINT_CONF }
        val rs = points[PoseJoint.RIGHT_SHOULDER]?.takeIf { it.confidence >= MIN_POINT_CONF }
        if (ls != null && rs != null) {
            return (rs.x - ls.x).toDouble() / scale.coerceAtLeast(0.05)
        }
        val lh = points[PoseJoint.LEFT_HIP]?.takeIf { it.confidence >= MIN_POINT_CONF }
        val rh = points[PoseJoint.RIGHT_HIP]?.takeIf { it.confidence >= MIN_POINT_CONF }
        if (lh != null && rh != null) {
            return (rh.x - lh.x).toDouble() / scale.coerceAtLeast(0.05)
        }
        return null
    }

    private fun computeKinematicScalar(points: Map<PoseJoint, PosePoint>, fallbackY: Double): Double {
        val knee = PoseMotionAnalyzer.extractAngleDeg(ExercisePattern.SQUAT, points)
        val elbow = PoseMotionAnalyzer.extractAngleDeg(ExercisePattern.BICEPS_CURL, points)
        val hip = PoseMotionAnalyzer.extractAngleDeg(ExercisePattern.HINGE_DEADLIFT, points)
        val shoulder = PoseMotionAnalyzer.extractAngleDeg(ExercisePattern.LATERAL_RAISE, points)
        var sum = 0.0
        var cnt = 0
        knee?.let { sum += it; cnt++ }
        elbow?.let { sum += it; cnt++ }
        hip?.let { sum += it; cnt++ }
        shoulder?.let { sum += it; cnt++ }
        return if (cnt > 0) sum / cnt else fallbackY * 180.0
    }

    private fun segmentDist(a: PosePoint?, b: PosePoint?): Double? {
        if (a == null || b == null) return null
        if (a.confidence < MIN_POINT_CONF || b.confidence < MIN_POINT_CONF) return null
        return if (a.hasWorld3D && b.hasWorld3D) {
            val dx = (a.wx - b.wx).toDouble()
            val dy = (a.wy - b.wy).toDouble()
            val dz = (a.wz - b.wz).toDouble()
            sqrt(dx * dx + dy * dy + dz * dz).takeIf { it >= 0.02 }
        } else {
            hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).takeIf { it >= 0.02 }
        }
    }

    private fun meanSegmentDist(p: Map<PoseJoint, PosePoint>, a1: PoseJoint, b1: PoseJoint, a2: PoseJoint, b2: PoseJoint): Double? {
        val d1 = segmentDist(p[a1], p[b1])
        val d2 = segmentDist(p[a2], p[b2])
        return when {
            d1 != null && d2 != null -> (d1 + d2) * 0.5
            d1 != null -> d1
            else -> d2
        }
    }

    private fun computeBodyFingerprint(points: Map<PoseJoint, PosePoint>): BodyFingerprint {
        val torso = meanSegmentDist(
            points,
            PoseJoint.LEFT_SHOULDER, PoseJoint.LEFT_HIP,
            PoseJoint.RIGHT_SHOULDER, PoseJoint.RIGHT_HIP
        ) ?: return BodyFingerprint(null, null, null, null, null, null)
        val shoulderW = segmentDist(points[PoseJoint.LEFT_SHOULDER], points[PoseJoint.RIGHT_SHOULDER])
        val hipW = segmentDist(points[PoseJoint.LEFT_HIP], points[PoseJoint.RIGHT_HIP])
        val upperArm = meanSegmentDist(points, PoseJoint.LEFT_SHOULDER, PoseJoint.LEFT_ELBOW, PoseJoint.RIGHT_SHOULDER, PoseJoint.RIGHT_ELBOW)
        val forearm = meanSegmentDist(points, PoseJoint.LEFT_ELBOW, PoseJoint.LEFT_WRIST, PoseJoint.RIGHT_ELBOW, PoseJoint.RIGHT_WRIST)
        val thigh = meanSegmentDist(points, PoseJoint.LEFT_HIP, PoseJoint.LEFT_KNEE, PoseJoint.RIGHT_HIP, PoseJoint.RIGHT_KNEE)
        val shin = meanSegmentDist(points, PoseJoint.LEFT_KNEE, PoseJoint.LEFT_ANKLE, PoseJoint.RIGHT_KNEE, PoseJoint.RIGHT_ANKLE)
        return BodyFingerprint(
            shoulderToTorso = shoulderW?.div(torso),
            hipToTorso = hipW?.div(torso),
            upperArmToTorso = upperArm?.div(torso),
            forearmToTorso = forearm?.div(torso),
            thighToTorso = thigh?.div(torso),
            shinToTorso = shin?.div(torso)
        )
    }

    private fun computeTorsoScale(points: Map<PoseJoint, PosePoint>): Double? {
        val ls = points[PoseJoint.LEFT_SHOULDER]
        val rs = points[PoseJoint.RIGHT_SHOULDER]
        val lh = points[PoseJoint.LEFT_HIP]
        val rh = points[PoseJoint.RIGHT_HIP]
        if ((ls == null && rs == null) || (lh == null && rh == null)) return null
        val sx = when {
            ls != null && rs != null -> (ls.x + rs.x) * 0.5
            ls != null -> ls.x
            else -> rs!!.x
        }.toDouble()
        val sy = when {
            ls != null && rs != null -> (ls.y + rs.y) * 0.5
            ls != null -> ls.y
            else -> rs!!.y
        }.toDouble()
        val hx = when {
            lh != null && rh != null -> (lh.x + rh.x) * 0.5
            lh != null -> lh.x
            else -> rh!!.x
        }.toDouble()
        val hy = when {
            lh != null && rh != null -> (lh.y + rh.y) * 0.5
            lh != null -> lh.y
            else -> rh!!.y
        }.toDouble()
        return hypot(sx - hx, sy - hy).takeIf { it >= 0.03 }
    }

    private fun boxIoU(a: NormBox, b: NormBox): Double {
        val ix1 = max(a.left, b.left)
        val iy1 = max(a.top, b.top)
        val ix2 = min(a.right, b.right)
        val iy2 = min(a.bottom, b.bottom)
        val inter = max(0.0, ix2 - ix1) * max(0.0, iy2 - iy1)
        val union = a.area + b.area - inter
        return if (union <= 1e-6) 0.0 else inter / union
    }

    private fun computeTrackStats(
        track: TrackState,
        pattern: ExercisePattern,
        totalFrames: Int
    ): RawTrackStats {
        val obs = track.observations
        val n = obs.size
        val areas = DoubleArray(n)
        val centerDists = DoubleArray(n)
        val scales = DoubleArray(n)
        val scalars = DoubleArray(n)
        var confSum = 0.0
        var pathX = 0.0
        val poses = ArrayList<Map<PoseJoint, PosePoint>>(n)
        for (i in 0 until n) {
            val d = obs[i]
            areas[i] = d.box.area
            centerDists[i] = hypot(d.cx - 0.5, d.cy - 0.5)
            scales[i] = d.scale
            scalars[i] = d.kinematicScalar
            confSum += d.coreConf
            if (i > 0) pathX += abs(d.cx - obs[i - 1].cx)
            poses += d.points
        }

        val medianArea = median(areas)
        val medianScale = median(scales)
        val avgConf = (confSum / n.coerceAtLeast(1)).coerceIn(0.0, 1.0)
        val durationRatio = (n.toDouble() / totalFrames.toDouble()).coerceIn(0.0, 1.0)
        val coverageScore = durationRatio * (0.4 + 0.6 * avgConf)

        val centerDistMedian = median(centerDists)
        val centerScore = (1.0 - centerDistMedian / 0.7071).coerceIn(0.0, 1.0)
        val angleRangeDeg = PoseMotionAnalyzer.maxMultiJointRange(pattern, poses)

        val scaleNorm = max(0.08, medianScale)
        val dispStd = if (n >= 4) {
            val jointStds = DoubleArray(PoseJoint.entries.size)
            var stdCount = 0
            for (joint in PoseJoint.entries) {
                var cnt = 0
                var sx = 0.0
                var sy = 0.0
                for (i in 0 until n) {
                    val p = obs[i].points[joint] ?: continue
                    if (p.confidence < MIN_POINT_CONF) continue
                    sx += p.x
                    sy += p.y
                    cnt++
                }
                if (cnt < 4) continue
                val mx = sx / cnt
                val my = sy / cnt
                var varSum = 0.0
                for (i in 0 until n) {
                    val p = obs[i].points[joint] ?: continue
                    if (p.confidence < MIN_POINT_CONF) continue
                    val dx = p.x - mx
                    val dy = p.y - my
                    varSum += dx * dx + dy * dy
                }
                jointStds[stdCount++] = sqrt(varSum / cnt) / scaleNorm
            }
            if (stdCount > 0) {
                val valid = jointStds.copyOf(stdCount).also { it.sort() }
                percentile(valid, 0.75)
            } else {
                0.0
            }
        } else {
            0.0
        }

        // 周期往复运动能量：统计运动信号的显著方向反转次数，过滤单次弯腰/走动
        val periodicScore = computePeriodicScore(scalars)

        // 穿行路人惩罚：短时出现 + 高度单向水平位移
        val netDriftX = if (n >= 2) abs(obs.last().cx - obs.first().cx) else 0.0
        val linearity = if (pathX > 0.05) netDriftX / pathX else 0.0
        val passerbyPenalty = if (netDriftX >= 0.28 && linearity >= 0.65 && durationRatio < 0.55) {
            ((netDriftX - 0.20) * 0.7 + (0.55 - durationRatio) * 0.45).coerceIn(0.0, 0.38)
        } else {
            0.0
        }

        val repBox = obs[n / 2].box

        return RawTrackStats(
            track = track,
            medianArea = medianArea,
            medianScale = medianScale,
            angleRangeDeg = angleRangeDeg,
            displacementStd = dispStd,
            periodicScore = periodicScore,
            passerbyPenalty = passerbyPenalty,
            coverageScore = coverageScore,
            centerScore = centerScore,
            representativeBox = repBox
        )
    }

    private fun computePeriodicScore(signal: DoubleArray): Double {
        if (signal.size < 6) return 0.0
        val sorted = signal.copyOf().also { it.sort() }
        val span = percentile(sorted, 0.95) - percentile(sorted, 0.05)
        if (span < 12.0) return 0.0
        val threshold = max(8.0, span * 0.25)
        var extrema = 0
        var lastExtreme = signal[0]
        var dir = 0
        for (i in 1 until signal.size) {
            val v = signal[i]
            when (dir) {
                0 -> {
                    if (v - lastExtreme >= threshold) {
                        dir = 1
                        lastExtreme = v
                    } else if (lastExtreme - v >= threshold) {
                        dir = -1
                        lastExtreme = v
                    }
                }
                1 -> {
                    if (v > lastExtreme) {
                        lastExtreme = v
                    } else if (lastExtreme - v >= threshold) {
                        extrema++
                        dir = -1
                        lastExtreme = v
                    }
                }
                -1 -> {
                    if (v < lastExtreme) {
                        lastExtreme = v
                    } else if (v - lastExtreme >= threshold) {
                        extrema++
                        dir = 1
                        lastExtreme = v
                    }
                }
            }
        }
        return (extrema / 4.0).coerceIn(0.0, 1.0)
    }

    private fun median(values: DoubleArray): Double {
        if (values.isEmpty()) return 0.0
        values.sort()
        val mid = values.size / 2
        return if (values.size % 2 == 1) values[mid] else (values[mid - 1] + values[mid]) * 0.5
    }

    private fun percentile(sortedValues: DoubleArray, p: Double): Double {
        if (sortedValues.isEmpty()) return 0.0
        val idx = (p.coerceIn(0.0, 1.0) * (sortedValues.size - 1)).toInt()
        return sortedValues[idx]
    }
}
