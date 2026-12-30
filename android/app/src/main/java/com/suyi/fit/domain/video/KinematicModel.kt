package com.suyi.fit.domain.video

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class MovementType(val label: String) {
    CYCLIC_BILATERAL("双侧周期"),
    CYCLIC_UNILATERAL("单侧发力"),
    CYCLIC_ALTERNATING("左右交替"),
    CYCLIC_COMPOUND("全身复合"),
    ISOMETRIC_HOLD("等长保持"),
    INSUFFICIENT("未检出有效周期")
}

data class FatigueTrend(
    val concentricSlowdownPct: Double,
    val romDropPct: Double,
    val summary: String
)

/**
 * 统一生物力学评估指标层：
 * 对任意未知动作输出可验证的通用指标，置信度或样本不足时保持 null，绝不虚构分数。
 */
data class UniversalBiometrics(
    val movementType: MovementType = MovementType.INSUFFICIENT,
    val primaryDriverLabel: String = "通用关节角",
    val metricUnit: String = "°",
    val phaseLabels: Pair<String, String> = "离心" to "向心",
    val romConsistencyScore: Double? = null,
    val bilateralSymmetryScore: Double? = null,
    val tempoConsistencyScore: Double? = null,
    val isometricHoldMs: Long? = null,
    val postureDriftDeg: Double? = null,
    val fatigueTrend: FatigueTrend? = null,
    val activeRegions: List<String> = emptyList(),
    val biomechanicalCues: List<String> = emptyList()
)

/**
 * 以骨盆/躯干为参考系的归一化全身运动学帧（支持 3D 世界坐标优先、2D 坐标平滑回退）。
 */
data class KinematicFrame(
    val timestampMs: Long,
    val torsoScale: Double,
    val torsoTiltDeg: Double?,
    val pelvisHeightPct: Double?,
    val leftWristRelYPct: Double?,
    val rightWristRelYPct: Double?,
    val leftWristSpreadPct: Double?,
    val rightWristSpreadPct: Double?,
    val leftAnkleRelYPct: Double?,
    val rightAnkleRelYPct: Double?,
    val anchorX: Double,
    val anchorY: Double,
    val confidence: Double,
    val used3D: Boolean
)

/**
 * 底层运动学特征提取器：
 * 将原始 MediaPipe 2D/3D 关键点转换为视角鲁棒、与身高/距离无关的躯干归一化运动学序列。
 */
object KinematicExtractor {

    private const val MIN_CONF = 0.42f

    fun extract(frames: List<PoseFrame>): List<KinematicFrame> {
        if (frames.isEmpty()) return emptyList()
        val out = ArrayList<KinematicFrame>(frames.size)
        for (frame in frames) {
            out += extractFrame(frame)
        }
        // A changing projected torso length must not turn a fixed hip into vertical travel.
        val scales = out.filter { it.pelvisHeightPct != null }.map { it.torsoScale }.sorted()
        if (scales.isNotEmpty()) {
            val scale = scales[scales.size / 2]
            for (i in out.indices) {
                val k = out[i]
                if (k.pelvisHeightPct != null) out[i] = k.copy(pelvisHeightPct = (1 - k.anchorY) * 100 / scale)
            }
        }
        return out
    }

    private fun extractFrame(frame: PoseFrame): KinematicFrame {
        val pts = frame.points
        val aspect = pts.values.firstOrNull()?.aspect ?: 1f
        val ls = pts[PoseJoint.LEFT_SHOULDER]?.takeIf { it.confidence >= MIN_CONF }
        val rs = pts[PoseJoint.RIGHT_SHOULDER]?.takeIf { it.confidence >= MIN_CONF }
        val lh = pts[PoseJoint.LEFT_HIP]?.takeIf { it.confidence >= MIN_CONF }
        val rh = pts[PoseJoint.RIGHT_HIP]?.takeIf { it.confidence >= MIN_CONF }
        val lw = pts[PoseJoint.LEFT_WRIST]?.takeIf { it.confidence >= MIN_CONF }
        val rw = pts[PoseJoint.RIGHT_WRIST]?.takeIf { it.confidence >= MIN_CONF }
        val la = pts[PoseJoint.LEFT_ANKLE]?.takeIf { it.confidence >= MIN_CONF }
        val ra = pts[PoseJoint.RIGHT_ANKLE]?.takeIf { it.confidence >= MIN_CONF }

        val shoulderMid = midpoint(ls, rs)
        val hipMid = midpoint(lh, rh)

        val use3D = shoulderMid != null && hipMid != null && shoulderMid.hasWorld3D && hipMid.hasWorld3D
        val torsoScale2D = if (shoulderMid != null && hipMid != null) {
            hypot((shoulderMid.x - hipMid.x).toDouble() * aspect, (shoulderMid.y - hipMid.y).toDouble())
        } else {
            estimateFallbackScale2D(pts)
        }.coerceAtLeast(0.06)

        val torsoScale3D = if (use3D) {
            val dx = (shoulderMid!!.wx - hipMid!!.wx).toDouble()
            val dy = (shoulderMid.wy - hipMid.wy).toDouble()
            val dz = (shoulderMid.wz - hipMid.wz).toDouble()
            sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.18)
        } else {
            torsoScale2D
        }

        // 躯干相对竖直方向的倾角（0° 站立直立，90° 水平平板/俯卧撑/俯身划船）
        val torsoTiltDeg = if (shoulderMid != null && hipMid != null) {
            if (use3D) {
                // MediaPipe 世界坐标 Y 轴向下，故髋->肩的竖直向上向量为 (0, -1, 0)
                val vx = (shoulderMid.wx - hipMid.wx).toDouble()
                val vy = (shoulderMid.wy - hipMid.wy).toDouble()
                val vz = (shoulderMid.wz - hipMid.wz).toDouble()
                val mag = sqrt(vx * vx + vy * vy + vz * vz)
                if (mag > 1e-4) {
                    val cosUp = (-vy / mag).coerceIn(-1.0, 1.0)
                    Math.toDegrees(acos(cosUp))
                } else null
            } else {
                val vx = (shoulderMid.x - hipMid.x).toDouble() * aspect
                val vy = (shoulderMid.y - hipMid.y).toDouble()
                val mag = hypot(vx, vy)
                if (mag > 1e-4) {
                    val cosUp = (-vy / mag).coerceIn(-1.0, 1.0)
                    Math.toDegrees(acos(cosUp))
                } else null
            }
        } else null

        // 重心（骨盆/躯干中心）垂向高度：以 2D 画面坐标向上为正，除以躯干长度得百分比行程（便于跳跃/引体/深蹲/提踵）
        val pelvisRefY = hipMid?.y?.toDouble()
        val pelvisHeightPct = pelvisRefY?.let { ((1.0 - it) / torsoScale2D) * 100.0 }

        // 手腕相对肩/躯干的垂向行程（向上为正，归一化为躯干长度百分比）
        fun relYPct(end: PosePoint?, ref: PosePoint?): Double? {
            if (end == null || ref == null) return null
            return if (use3D && end.hasWorld3D && ref.hasWorld3D) {
                ((ref.wy - end.wy).toDouble() / torsoScale3D) * 100.0
            } else {
                ((ref.y - end.y).toDouble() / torsoScale2D) * 100.0
            }
        }

        // 手腕相对躯干中线的水平展开距离（归一化为躯干长度百分比，覆盖飞鸟/开合跳/侧展）
        fun spreadPct(end: PosePoint?, ref: PosePoint?): Double? {
            if (end == null || ref == null) return null
            return if (use3D && end.hasWorld3D && ref.hasWorld3D) {
                val dx = (end.wx - ref.wx).toDouble()
                val dz = (end.wz - ref.wz).toDouble()
                (hypot(dx, dz) / torsoScale3D) * 100.0
            } else {
                (abs(end.x - ref.x).toDouble() * aspect / torsoScale2D) * 100.0
            }
        }

        val wristRef = shoulderMid ?: hipMid
        val leftWristRelY = relYPct(lw, wristRef)
        val rightWristRelY = relYPct(rw, wristRef)
        val leftWristSpread = spreadPct(lw, wristRef)
        val rightWristSpread = spreadPct(rw, wristRef)
        val leftAnkleRelY = relYPct(la, hipMid)
        val rightAnkleRelY = relYPct(ra, hipMid)

        var confSum = 0.0
        var confCnt = 0
        for (p in pts.values) {
            if (p.confidence >= MIN_CONF) {
                confSum += p.confidence
                confCnt++
            }
        }
        val avgConf = if (confCnt > 0) confSum / confCnt else 0.0
        val anchor = hipMid ?: shoulderMid ?: pts.values.firstOrNull()

        return KinematicFrame(
            timestampMs = frame.timestampMs,
            torsoScale = torsoScale2D,
            torsoTiltDeg = torsoTiltDeg,
            pelvisHeightPct = pelvisHeightPct,
            leftWristRelYPct = leftWristRelY,
            rightWristRelYPct = rightWristRelY,
            leftWristSpreadPct = leftWristSpread,
            rightWristSpreadPct = rightWristSpread,
            leftAnkleRelYPct = leftAnkleRelY,
            rightAnkleRelYPct = rightAnkleRelY,
            anchorX = (anchor?.x?.toDouble() ?: 0.5) * aspect,
            anchorY = anchor?.y?.toDouble() ?: 0.5,
            confidence = avgConf,
            used3D = use3D
        )
    }

    private fun midpoint(a: PosePoint?, b: PosePoint?): PosePoint? = when {
        a != null && b != null -> PosePoint(
            x = (a.x + b.x) * 0.5f,
            y = (a.y + b.y) * 0.5f,
            confidence = min(a.confidence, b.confidence),
            wx = if (a.hasWorld3D && b.hasWorld3D) (a.wx + b.wx) * 0.5f else Float.NaN,
            wy = if (a.hasWorld3D && b.hasWorld3D) (a.wy + b.wy) * 0.5f else Float.NaN,
            wz = if (a.hasWorld3D && b.hasWorld3D) (a.wz + b.wz) * 0.5f else Float.NaN
        )
        a != null -> a
        else -> b
    }

    private fun estimateFallbackScale2D(pts: Map<PoseJoint, PosePoint>): Double {
        var minX = 1.0
        var maxX = 0.0
        var minY = 1.0
        var maxY = 0.0
        var cnt = 0
        for (p in pts.values) {
            if (p.confidence < MIN_CONF) continue
            if (p.x < minX) minX = p.x.toDouble()
            if (p.x > maxX) maxX = p.x.toDouble()
            if (p.y < minY) minY = p.y.toDouble()
            if (p.y > maxY) maxY = p.y.toDouble()
            cnt++
        }
        return if (cnt >= 2) max((maxX - minX) * (pts.values.firstOrNull()?.aspect ?: 1f), maxY - minY) * 0.5 else 0.25
    }

    /** 基于逐次动作计算 ROM 一致性（0–100%）。 */
    fun computeRomConsistency(reps: List<RepMotionDetail>): Double? {
        if (reps.size < 2) return null
        val mean = reps.map { it.romDeg }.average()
        if (mean < 1e-3) return null
        var varSum = 0.0
        for (r in reps) {
            val d = r.romDeg - mean
            varSum += d * d
        }
        val cv = sqrt(varSum / reps.size) / mean
        return ((1.0 - cv * 1.4) * 100.0).coerceIn(0.0, 100.0)
    }

    /** 基于逐次动作总耗时计算节奏一致性（0–100%）。 */
    fun computeTempoConsistency(reps: List<RepMotionDetail>): Double? {
        if (reps.size < 2) return null
        val durations = reps.map { (it.endMs - it.startMs).toDouble().coerceAtLeast(1.0) }
        val mean = durations.average()
        var varSum = 0.0
        for (d in durations) {
            val diff = d - mean
            varSum += diff * diff
        }
        val cv = sqrt(varSum / durations.size) / mean
        return ((1.0 - cv * 1.2) * 100.0).coerceIn(0.0, 100.0)
    }

    /** 组内疲劳衰减评估（至少 3 次动作对比前段与末段向心耗时及幅度）。 */
    fun computeFatigueTrend(reps: List<RepMotionDetail>): FatigueTrend? {
        if (reps.size < 3) return null
        val bucket = max(1, min(2, reps.size / 3))
        val first = reps.take(bucket)
        val last = reps.takeLast(bucket)

        val firstDrive = first.map { max(it.concentricMs, 150L) }.average()
        val lastDrive = last.map { max(it.concentricMs, 150L) }.average()
        val slowdownPct = ((lastDrive - firstDrive) / firstDrive) * 100.0

        val firstRom = first.map { it.romDeg }.average().coerceAtLeast(1.0)
        val lastRom = last.map { it.romDeg }.average()
        val romDropPct = ((firstRom - lastRom) / firstRom) * 100.0

        val summary = when {
            slowdownPct >= 22.0 && romDropPct >= 10.0 ->
                "末段该阶段用时增加 ${slowdownPct.roundToInt()}%、幅度回落 -${romDropPct.roundToInt()}%"
            slowdownPct >= 20.0 ->
                "末段该阶段用时增加 ${slowdownPct.roundToInt()}%"
            romDropPct >= 12.0 ->
                "末段动作幅度减少 ${romDropPct.roundToInt()}%"
            else ->
                "组内节奏与动作幅度保持稳定"
        }
        return FatigueTrend(
            concentricSlowdownPct = slowdownPct,
            romDropPct = romDropPct,
            summary = summary
        )
    }
}
