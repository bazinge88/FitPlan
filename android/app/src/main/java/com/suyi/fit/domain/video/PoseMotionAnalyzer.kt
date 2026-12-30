package com.suyi.fit.domain.video

import com.suyi.fit.domain.RepObservation
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class PoseJoint {
    NOSE,
    LEFT_SHOULDER,
    RIGHT_SHOULDER,
    LEFT_ELBOW,
    RIGHT_ELBOW,
    LEFT_WRIST,
    RIGHT_WRIST,
    LEFT_HIP,
    RIGHT_HIP,
    LEFT_KNEE,
    RIGHT_KNEE,
    LEFT_ANKLE,
    RIGHT_ANKLE,
    LEFT_HEEL,
    RIGHT_HEEL,
    LEFT_FOOT_INDEX,
    RIGHT_FOOT_INDEX
}

/**
 * 关键点坐标：
 * - (x, y) 为归一化 2D 画面坐标 [0, 1]，用于骨架叠加与 2D 追踪；
 * - (wx, wy, wz) 为可选的 MediaPipe 3D 世界坐标（单位米，髋部中心为原点），
 *   存在时用于视角无关的真实 3D 关节角计算，避免正面/斜角拍摄时 2D 投影失真。
 */
data class PosePoint(
    val x: Float,
    val y: Float,
    val confidence: Float,
    val wx: Float = Float.NaN,
    val wy: Float = Float.NaN,
    val wz: Float = Float.NaN,
    // x and y are normalized independently. Convert dx to height units for geometry.
    val aspect: Float = 1f
) {
    val hasWorld3D: Boolean
        get() = wx.isFinite() && wy.isFinite() && wz.isFinite()
}

data class PoseFrame(
    val timestampMs: Long,
    val points: Map<PoseJoint, PosePoint>
)

enum class PhaseOrder { ECCENTRIC_FIRST, CONCENTRIC_FIRST }

/**
 * 动作语义模板插件（叠加在通用运动学框架之上）：
 * - GENERAL 为零配置自动发现模式，自动覆盖关节角、端效器位移、重心升降、躯干俯仰与等长保持；
 * - 具体动作模板为常见力量动作提供优先驱动轴与更贴切的相位语义（离心/向心）。
 */
enum class ExercisePattern(val label: String, val phaseOrder: PhaseOrder) {
    GENERAL("自动通用", PhaseOrder.ECCENTRIC_FIRST),
    SQUAT("深蹲", PhaseOrder.ECCENTRIC_FIRST),
    PUSHUP("俯卧撑", PhaseOrder.ECCENTRIC_FIRST),
    BICEPS_CURL("哑铃弯举", PhaseOrder.CONCENTRIC_FIRST),
    HINGE_DEADLIFT("硬拉", PhaseOrder.ECCENTRIC_FIRST),
    PRESS("卧推 / 推举", PhaseOrder.ECCENTRIC_FIRST),
    PULL("引体 / 划船", PhaseOrder.CONCENTRIC_FIRST),
    LATERAL_RAISE("侧平举", PhaseOrder.CONCENTRIC_FIRST);

    companion object {
        fun infer(exerciseId: String, exerciseName: String): ExercisePattern {
            val text = "$exerciseId $exerciseName".lowercase()
            return when {
                text.contains("蹲") || text.contains("squat") || text.contains("lunge") ||
                    text.contains("弓步") || text.contains("弓箭步") || text.contains("分腿") -> SQUAT
                text.contains("俯卧撑") || text.contains("pushup") || text.contains("push-up") ||
                    text.contains("push up") -> PUSHUP
                text.contains("弯举") || text.contains("curl") -> BICEPS_CURL
                text.contains("硬拉") || text.contains("deadlift") || text.contains("rdl") ||
                    text.contains("臀推") || text.contains("hip thrust") -> HINGE_DEADLIFT
                text.contains("侧平举") || text.contains("前平举") || text.contains("lateral") ||
                    text.contains("raise") || text.contains("拉举") || text.contains("pullover") ||
                    text.contains("肩环绕") || text.contains("飞鸟") -> LATERAL_RAISE
                text.contains("推") || text.contains("press") || text.contains("ohp") ||
                    text.contains("bench") -> PRESS
                text.contains("引体") || text.contains("划船") || text.contains("下拉") ||
                    text.contains("pull") || text.contains("row") || text.contains("chin") -> PULL
                else -> GENERAL
            }
        }
    }
}

data class MotionSample(val timestampMs: Long, val value: Double, val speed: Double)

data class RepMotionDetail(
    val repIndex: Int,
    val startMs: Long,
    val turnMs: Long,
    val endMs: Long,
    val eccentricMs: Long,
    val pauseMs: Long,
    val concentricMs: Long,
    val minAngleDeg: Double,
    val maxAngleDeg: Double,
    val romDeg: Double,
    val stabilityScore: Double?,
    val confidence: Double,
    val isPeakTurn: Boolean = false,
    val side: String? = null,
    val speedTrace: List<MotionSample> = emptyList(),
    val meanSpeed: Double? = null
) {
    /** 折返点核心指标值：谷值动作为最低值，峰值动作为最高值。 */
    val turnAngleDeg: Double get() = if (isPeakTurn) maxAngleDeg else minAngleDeg

    fun toRepObservation(): RepObservation = RepObservation(
        startMs = startMs,
        turnMs = turnMs,
        endMs = endMs,
        minJointAngleDegrees = minAngleDeg,
        confidence = confidence
    )
}

data class MotionAnalysisReport(
    val pattern: ExercisePattern,
    val reps: List<RepMotionDetail>,
    val avgConfidence: Double,
    val avgEccentricMs: Long?,
    val avgPauseMs: Long?,
    val avgConcentricMs: Long?,
    val avgRomDeg: Double?,
    val stabilityScore: Double?,
    val angleSeries: List<Pair<Long, Double>>,
    val qualityWarnings: List<String>,
    val biometrics: UniversalBiometrics = UniversalBiometrics()
) {
    val autoRepCount: Int get() = reps.size
    val speedUnit: String get() = biometrics.metricUnit + "/秒"
    val meanSpeed: Double? = reps.mapNotNull { it.meanSpeed }.takeIf { it.isNotEmpty() }?.average()
    val peakSpeed: Double? = reps.maxOfOrNull { rep -> rep.speedTrace.maxOfOrNull { it.speed } ?: -1.0 }
        ?.takeIf { it >= 0 }
}

/**
 * 纯 Kotlin 分层通用运动生物力学分析引擎（v3）：
 * 1. 底层运动学表示（KinematicExtractor）：基于 MediaPipe 3D 世界坐标与 2D 画面构建骨盆/躯干归一化运动特征；
 * 2. 主运动轴自动发现：在 4 个双侧关节角通道 + 5 个躯干/端效器/重心通道中自动识别主导运动驱动信号，
 *    区分双侧周期、单侧发力、左右交替、全身复合与等长静态保持（平板/静蹲/悬垂）；
 * 3. 信号滤波与拓扑分段：速度感知尖峰滤波 + 时间加权零相位高斯平滑 + 拓扑显著度分段 + 平台裁剪；
 * 4. 统一生物力学评估指标层：ROM 一致性、左右对称性、节奏一致性、轨迹稳定性与组内疲劳衰减趋势；
 *    具体动作模板（ExercisePattern）作为轻量语义插件叠加其上，绝不把算法绑死在少数预设动作。
 */
object PoseMotionAnalyzer {

    private const val MIN_POINT_CONFIDENCE = 0.45f
    private const val RELIABLE_CONFIDENCE = 0.55
    private const val MIN_REP_DURATION_MS = 400L
    private const val GAUSS_SIGMA_MS = 75.0
    private const val GAUSS_RADIUS_MS = 220L
    private const val MIN_ISOMETRIC_HOLD_MS = 2_000L

    private data class JointTriplet(
        val a: PoseJoint,
        val b: PoseJoint,
        val c: PoseJoint
    )

    private data class ChannelSpec(
        val id: String,
        val label: String,
        val region: String,
        val isUpperBody: Boolean,
        val left: JointTriplet,
        val right: JointTriplet,
        val leftAnchor: PoseJoint,
        val rightAnchor: PoseJoint,
        val defaultMinRom: Double
    )

    private enum class BodyFeatureKind(
        val label: String,
        val region: String,
        val isUpperBody: Boolean,
        val unit: String,
        val minExcursion: Double,
        val isBilateral: Boolean
    ) {
        TORSO_TILT("躯干俯仰", "核心/躯干", false, "°", 22.0, false),
        WRIST_VERTICAL("手腕垂向行程", "上肢", true, "%躯干", 36.0, true),
        WRIST_SPREAD("手臂水平开合", "上肢/胸背", true, "%躯干", 32.0, true),
        COM_VERTICAL("髋部上下移动", "全身", false, "%躯干", 26.0, false),
        ANKLE_VERTICAL("下肢抬举行程", "下肢/核心", false, "%躯干", 34.0, true)
    }

    private val KNEE_CHANNEL = ChannelSpec(
        id = "knee",
        label = "膝关节屈伸",
        region = "下肢",
        isUpperBody = false,
        left = JointTriplet(PoseJoint.LEFT_HIP, PoseJoint.LEFT_KNEE, PoseJoint.LEFT_ANKLE),
        right = JointTriplet(PoseJoint.RIGHT_HIP, PoseJoint.RIGHT_KNEE, PoseJoint.RIGHT_ANKLE),
        leftAnchor = PoseJoint.LEFT_KNEE,
        rightAnchor = PoseJoint.RIGHT_KNEE,
        defaultMinRom = 24.0
    )
    private val ELBOW_CHANNEL = ChannelSpec(
        id = "elbow",
        label = "肘关节屈伸",
        region = "上肢",
        isUpperBody = true,
        left = JointTriplet(PoseJoint.LEFT_SHOULDER, PoseJoint.LEFT_ELBOW, PoseJoint.LEFT_WRIST),
        right = JointTriplet(PoseJoint.RIGHT_SHOULDER, PoseJoint.RIGHT_ELBOW, PoseJoint.RIGHT_WRIST),
        leftAnchor = PoseJoint.LEFT_ELBOW,
        rightAnchor = PoseJoint.RIGHT_ELBOW,
        defaultMinRom = 24.0
    )
    private val HIP_CHANNEL = ChannelSpec(
        id = "hip",
        label = "髋关节铰链",
        region = "下肢/髋部",
        isUpperBody = false,
        left = JointTriplet(PoseJoint.LEFT_SHOULDER, PoseJoint.LEFT_HIP, PoseJoint.LEFT_KNEE),
        right = JointTriplet(PoseJoint.RIGHT_SHOULDER, PoseJoint.RIGHT_HIP, PoseJoint.RIGHT_KNEE),
        leftAnchor = PoseJoint.LEFT_HIP,
        rightAnchor = PoseJoint.RIGHT_HIP,
        defaultMinRom = 22.0
    )
    private val SHOULDER_CHANNEL = ChannelSpec(
        id = "shoulder",
        label = "肩关节抬举",
        region = "上肢/肩部",
        isUpperBody = true,
        left = JointTriplet(PoseJoint.LEFT_HIP, PoseJoint.LEFT_SHOULDER, PoseJoint.LEFT_ELBOW),
        right = JointTriplet(PoseJoint.RIGHT_HIP, PoseJoint.RIGHT_SHOULDER, PoseJoint.RIGHT_ELBOW),
        leftAnchor = PoseJoint.LEFT_SHOULDER,
        rightAnchor = PoseJoint.RIGHT_SHOULDER,
        defaultMinRom = 26.0
    )
    private val ALL_CHANNELS = listOf(KNEE_CHANNEL, HIP_CHANNEL, ELBOW_CHANNEL, SHOULDER_CHANNEL)

    private data class SideSample(
        val frameIndex: Int,
        val timestampMs: Long,
        val angleDeg: Double,
        val confidence: Double,
        val anchorX: Double,
        val anchorY: Double,
        val scale: Double,
        val used3D: Boolean
    )

    private class SignalSeries(
        val timestamps: LongArray,
        val rawAngles: DoubleArray,
        val smoothAngles: DoubleArray,
        val confidences: DoubleArray,
        val anchorX: DoubleArray,
        val anchorY: DoubleArray,
        val scales: DoubleArray,
        val used3DCount: Int
    ) {
        val size: Int get() = timestamps.size
    }

    private enum class LateralityMode { BILATERAL_SYNC, UNILATERAL, ALTERNATING, SINGLE_CHANNEL }

    private sealed interface BuiltSeries {
        val display: SignalSeries
        val lowConfFrames: Int
        val laterality: LateralityMode
        val bilateralSymmetry: Double?

        data class Single(
            val series: SignalSeries,
            override val lowConfFrames: Int,
            override val laterality: LateralityMode,
            override val bilateralSymmetry: Double?
        ) : BuiltSeries {
            override val display: SignalSeries get() = series
        }

        data class Alternating(
            val left: SignalSeries,
            val right: SignalSeries,
            override val display: SignalSeries,
            override val lowConfFrames: Int,
            override val bilateralSymmetry: Double?
        ) : BuiltSeries {
            override val laterality: LateralityMode get() = LateralityMode.ALTERNATING
        }
    }

    private data class PolaritySegmentation(
        val detectPeak: Boolean,
        val reps: List<RepMotionDetail>
    )

    private data class DriverEvaluation(
        val label: String,
        val region: String,
        val isUpperBody: Boolean,
        val isJointAngle: Boolean,
        val unit: String,
        val minExcursion: Double,
        val built: BuiltSeries,
        val reps: List<RepMotionDetail>,
        val span: Double,
        val score: Double
    )

    fun analyze(
        pattern: ExercisePattern,
        frames: List<PoseFrame>
    ): MotionAnalysisReport {
        if (frames.isEmpty()) {
            return MotionAnalysisReport(
                pattern = pattern,
                reps = emptyList(),
                avgConfidence = 0.0,
                avgEccentricMs = null,
                avgPauseMs = null,
                avgConcentricMs = null,
                avgRomDeg = null,
                stabilityScore = null,
                angleSeries = emptyList(),
                qualityWarnings = listOf("未提取到有效视频帧"),
                biometrics = UniversalBiometrics(movementType = MovementType.INSUFFICIENT)
            )
        }

        val sorted = if (isSortedByTime(frames)) frames else frames.sortedBy { it.timestampMs }
        val kinematics = if (pattern == ExercisePattern.GENERAL) KinematicExtractor.extract(sorted) else emptyList()
        var clippedFrames = 0
        for (i in sorted.indices) {
            if (hasClippedEdge(sorted[i].points)) clippedFrames++
        }

        val warnings = mutableListOf<String>()
        if (clippedFrames > sorted.size * 0.25) {
            warnings += "部分肢体靠近画面边缘，建议调整机位拍全全身"
        }

        val chosen: DriverEvaluation
        val activeRegions: List<String>
        val isCompound: Boolean

        if (pattern == ExercisePattern.GENERAL) {
            val evaluations = evaluateAllUniversalDrivers(sorted, kinematics)
            // A large one-off camera movement must not outrank a repeated limb cycle.
            chosen = evaluations.maxWithOrNull(compareBy<DriverEvaluation> { min(it.reps.size, 2) }.thenBy { it.score })
                ?: evaluateJointChannel(KNEE_CHANNEL, sorted, pattern, KNEE_CHANNEL.defaultMinRom)
            val activeUpper = evaluations.any { it.isUpperBody && it.reps.isNotEmpty() && it.span >= it.minExcursion * 1.15 }
            val activeLower = evaluations.any { !it.isUpperBody && it.reps.isNotEmpty() && it.span >= it.minExcursion * 1.15 }
            isCompound = activeUpper && activeLower && chosen.reps.isNotEmpty()
            activeRegions = buildList {
                if (activeLower) add("下肢/核心")
                if (activeUpper) add("上肢")
                if (isEmpty() && chosen.reps.isNotEmpty()) add(chosen.region)
            }
        } else {
            val ch = channelFor(pattern)
            chosen = evaluateJointChannel(ch, sorted, pattern, minRomFor(pattern))
            isCompound = false
            activeRegions = if (chosen.reps.isNotEmpty()) listOf(ch.region) else emptyList()
        }

        val displaySeries = chosen.built.display
        val lowConfFrames = chosen.built.lowConfFrames

        if (displaySeries.size < 4) {
            val avgC = meanOf(displaySeries.confidences)
            warnings += "有效关键点帧过少，可能因严重遮挡或无人入镜，请改用其他角度或手动修正"
            return MotionAnalysisReport(
                pattern = pattern,
                reps = emptyList(),
                avgConfidence = avgC,
                avgEccentricMs = null,
                avgPauseMs = null,
                avgConcentricMs = null,
                avgRomDeg = null,
                stabilityScore = null,
                angleSeries = toAnglePairs(displaySeries),
                qualityWarnings = warnings,
                biometrics = UniversalBiometrics(
                    movementType = MovementType.INSUFFICIENT,
                    primaryDriverLabel = chosen.label,
                    metricUnit = chosen.unit
                )
            )
        }

        val avgConf = if (chosen.reps.isEmpty()) meanOf(displaySeries.confidences)
            else chosen.reps.map { it.confidence }.average()
        if (avgConf < RELIABLE_CONFIDENCE || lowConfFrames > sorted.size * 0.4) {
            warnings += "部分画面置信度偏低（${(avgConf * 100).roundToInt()}%），建议核对自动计数"
        }

        val reps = chosen.reps.map { rep ->
            val series = when (val built = chosen.built) {
                is BuiltSeries.Single -> built.series
                is BuiltSeries.Alternating -> if (rep.side == "左") built.left else built.right
            }
            attachSpeed(rep, series)
        }
        if (reps.isNotEmpty() && reps.any { it.meanSpeed == null }) {
            warnings += "部分片段采样过疏或关节遮挡，缺失的速度不参与均值。可试用更短、拍摄更清楚的视频。"
        }
        val used3D = displaySeries.used3DCount > displaySeries.size / 2
        val driverTitle = if (used3D && chosen.isJointAngle) "${chosen.label} (3D)" else chosen.label

        // 若未检出周期性往复次数，进一步检测是否为等长静态保持（如平板支撑、靠墙静蹲、悬垂、静力支撑）
        val isometric = if (pattern == ExercisePattern.GENERAL && reps.isEmpty() && avgConf >= RELIABLE_CONFIDENCE) {
            detectIsometricHold(sorted, kinematics)
        } else {
            null
        }

        if (reps.isEmpty() && isometric == null) {
            warnings += "未检测到完整动作周期（幅度不足 ${chosen.minExcursion.roundToInt()}${chosen.unit} 或机位受遮挡）"
        }
        warnings += if (used3D) {
            "单摄像头估算 3D 姿态，遮挡和拍摄角度会影响结果"
        } else {
            "2D 单目画面仅测算平面投影运动学与轨迹稳定性，仅供参考"
        }

        val movementType = when {
            isometric != null -> MovementType.ISOMETRIC_HOLD
            reps.isEmpty() -> MovementType.INSUFFICIENT
            isCompound -> MovementType.CYCLIC_COMPOUND
            chosen.built.laterality == LateralityMode.ALTERNATING -> MovementType.CYCLIC_ALTERNATING
            chosen.built.laterality == LateralityMode.UNILATERAL -> MovementType.CYCLIC_UNILATERAL
            else -> MovementType.CYCLIC_BILATERAL
        }

        val validStabilities = reps.mapNotNull { it.stabilityScore }
        val overallStability = when {
            isometric != null -> isometric.stabilityScore
            validStabilities.isNotEmpty() && avgConf >= RELIABLE_CONFIDENCE -> validStabilities.average()
            else -> null
        }

        val romConsistency = KinematicExtractor.computeRomConsistency(reps)
        val tempoConsistency = KinematicExtractor.computeTempoConsistency(reps)
        val fatigueTrend = KinematicExtractor.computeFatigueTrend(reps)
        val symmetry = computeBilateralSymmetry(chosen.built, reps)
        val phaseLabels = pattern.phaseNames

        val cues = buildBiomechanicalCues(
            movementType = movementType,
            driverLabel = isometric?.postureLabel ?: driverTitle,
            romConsistency = romConsistency,
            symmetry = symmetry,
            fatigue = fatigueTrend,
            isometric = isometric
        )

        val biometrics = UniversalBiometrics(
            movementType = movementType,
            primaryDriverLabel = isometric?.postureLabel ?: driverTitle,
            metricUnit = if (isometric != null) "s" else chosen.unit,
            phaseLabels = phaseLabels,
            romConsistencyScore = romConsistency,
            bilateralSymmetryScore = symmetry,
            tempoConsistencyScore = tempoConsistency,
            isometricHoldMs = isometric?.holdMs,
            postureDriftDeg = isometric?.driftDeg,
            fatigueTrend = fatigueTrend,
            activeRegions = activeRegions,
            biomechanicalCues = cues
        )

        return MotionAnalysisReport(
            pattern = pattern,
            reps = reps,
            avgConfidence = avgConf,
            avgEccentricMs = reps.takeIf { it.isNotEmpty() }?.map { it.eccentricMs }?.average()?.roundToLongSafe(),
            avgPauseMs = reps.takeIf { it.isNotEmpty() }?.map { it.pauseMs }?.average()?.roundToLongSafe(),
            avgConcentricMs = reps.takeIf { it.isNotEmpty() }?.map { it.concentricMs }?.average()?.roundToLongSafe(),
            avgRomDeg = reps.takeIf { it.isNotEmpty() }?.map { it.romDeg }?.average(),
            stabilityScore = overallStability,
            angleSeries = toAnglePairs(displaySeries),
            qualityWarnings = warnings,
            biometrics = biometrics
        )
    }

    /** 加载历史已保存报告时，基于时间轴和逐次数据补全统一生物力学指标（兼容旧 v6 Room 数据，零迁移成本）。 */
    fun enrichSavedReport(
        pattern: ExercisePattern,
        reps: List<RepMotionDetail>,
        frames: List<PoseFrame>,
        avgConfidence: Double
    ): UniversalBiometrics {
        if (frames.size >= 4) {
            val recalculated = analyze(pattern, frames)
            val fresh = recalculated.biometrics
            if (reps.isEmpty()) return if (fresh.isometricHoldMs != null) fresh else UniversalBiometrics()
            if (pattern == ExercisePattern.GENERAL && (recalculated.reps.size != reps.size || reps.zip(recalculated.reps).any { (old, new) -> abs(old.romDeg - new.romDeg) > 5.0 || abs(old.turnMs - new.turnMs) > 300 })) {
                return UniversalBiometrics(primaryDriverLabel = "历史轨迹", metricUnit = "（单位未知）",
                    phaseLabels = "前半程" to "后半程", movementType = MovementType.CYCLIC_BILATERAL)
            }
            val romC = KinematicExtractor.computeRomConsistency(reps)
            val tempoC = KinematicExtractor.computeTempoConsistency(reps)
            val fatigue = KinematicExtractor.computeFatigueTrend(reps)
            return fresh.copy(
                romConsistencyScore = romC,
                tempoConsistencyScore = tempoC,
                fatigueTrend = fatigue
            )
        }
        return UniversalBiometrics(
            movementType = if (reps.isNotEmpty()) MovementType.CYCLIC_BILATERAL else MovementType.INSUFFICIENT,
            primaryDriverLabel = if (pattern == ExercisePattern.GENERAL) "通用运动" else pattern.label,
            metricUnit = if (pattern == ExercisePattern.GENERAL) "（单位未知）" else "°",
            phaseLabels = pattern.phaseNames,
            romConsistencyScore = KinematicExtractor.computeRomConsistency(reps),
            tempoConsistencyScore = KinematicExtractor.computeTempoConsistency(reps),
            fatigueTrend = KinematicExtractor.computeFatigueTrend(reps),
            biomechanicalCues = if (avgConfidence < RELIABLE_CONFIDENCE) listOf("历史报告置信度偏低，部分指标未评估") else emptyList()
        )
    }

    private fun evaluateAllUniversalDrivers(
        sorted: List<PoseFrame>,
        kinematics: List<KinematicFrame>
    ): List<DriverEvaluation> {
        val out = ArrayList<DriverEvaluation>(ALL_CHANNELS.size + BodyFeatureKind.entries.size)
        for (ch in ALL_CHANNELS) {
            out += evaluateJointChannel(ch, sorted, ExercisePattern.GENERAL, ch.defaultMinRom)
        }
        for (kind in BodyFeatureKind.entries) {
            out += evaluateBodyFeatureDriver(kind, kinematics)
        }
        return out
    }

    private fun driverStrength(reps: List<RepMotionDetail>, span: Double, minimum: Double): Double {
        if (reps.isEmpty()) return span / minimum
        val amplitudes = DoubleArray(reps.size) { reps[it].romDeg }
        return (medianPrefix(amplitudes, amplitudes.size) / minimum).coerceAtMost(6.0)
    }

    private fun evaluateJointChannel(
        channel: ChannelSpec,
        sorted: List<PoseFrame>,
        pattern: ExercisePattern,
        minRom: Double
    ): DriverEvaluation {
        val built = buildSeriesForChannel(sorted, channel)
        val reps = segmentBuiltSeries(built, pattern, minRom)
        val span = robustSpan(built.display.smoothAngles, built.display.size)
        val cov = built.display.size.toDouble() / sorted.size.coerceAtLeast(1)
        val normSpan = driverStrength(reps, span, minRom)
        // 关节角在物理直觉和精度上最直观，同次同幅时给予温和先验加权（1.15x）
        val repBonus = if (reps.isNotEmpty()) 2.2 + min(reps.size, 20) * 0.08 else 0.0
        val score = (repBonus + normSpan * (0.45 + 0.55 * cov)) * 1.15
        return DriverEvaluation(
            label = channel.label,
            region = channel.region,
            isUpperBody = channel.isUpperBody,
            isJointAngle = true,
            unit = "°",
            minExcursion = minRom,
            built = built,
            reps = reps,
            span = span,
            score = score
        )
    }

    private fun evaluateBodyFeatureDriver(
        kind: BodyFeatureKind,
        kinematics: List<KinematicFrame>
    ): DriverEvaluation {
        val built = buildSeriesForBodyFeature(kind, kinematics)
        val reps = segmentBuiltSeries(built, ExercisePattern.GENERAL, kind.minExcursion)
        val span = robustSpan(built.display.smoothAngles, built.display.size)
        val cov = built.display.size.toDouble() / kinematics.size.coerceAtLeast(1)
        val normSpan = driverStrength(reps, span, kind.minExcursion)
        val repBonus = if (reps.isNotEmpty()) 2.0 + min(reps.size, 20) * 0.08 else 0.0
        val score = repBonus + normSpan * (0.45 + 0.55 * cov)
        return DriverEvaluation(
            label = kind.label,
            region = kind.region,
            isUpperBody = kind.isUpperBody,
            isJointAngle = false,
            unit = kind.unit,
            minExcursion = kind.minExcursion,
            built = built,
            reps = reps,
            span = span,
            score = score
        )
    }

    private fun buildSeriesForBodyFeature(
        kind: BodyFeatureKind,
        kinematics: List<KinematicFrame>
    ): BuiltSeries {
        val n = kinematics.size
        if (!kind.isBilateral) {
            val samples = ArrayList<SideSample>(n)
            var lowConf = 0
            for (i in 0 until n) {
                val kf = kinematics[i]
                val v = when (kind) {
                    BodyFeatureKind.TORSO_TILT -> kf.torsoTiltDeg
                    BodyFeatureKind.COM_VERTICAL -> kf.pelvisHeightPct
                    else -> null
                }
                if (v != null && kf.confidence >= MIN_POINT_CONFIDENCE) {
                    samples += SideSample(
                        frameIndex = i,
                        timestampMs = kf.timestampMs,
                        angleDeg = v,
                        confidence = kf.confidence,
                        anchorX = kf.anchorX,
                        anchorY = kf.anchorY,
                        scale = kf.torsoScale,
                        used3D = kf.used3D
                    )
                } else {
                    lowConf++
                }
            }
            return BuiltSeries.Single(buildSignalSeries(samples), lowConf, LateralityMode.SINGLE_CHANNEL, null)
        }

        val leftByFrame = arrayOfNulls<SideSample>(n)
        val rightByFrame = arrayOfNulls<SideSample>(n)
        var nL = 0
        var nR = 0
        var confSumL = 0.0
        var confSumR = 0.0
        var lowConf = 0

        for (i in 0 until n) {
            val kf = kinematics[i]
            val lVal = when (kind) {
                BodyFeatureKind.WRIST_VERTICAL -> kf.leftWristRelYPct
                BodyFeatureKind.WRIST_SPREAD -> kf.leftWristSpreadPct
                BodyFeatureKind.ANKLE_VERTICAL -> kf.leftAnkleRelYPct
                else -> null
            }
            val rVal = when (kind) {
                BodyFeatureKind.WRIST_VERTICAL -> kf.rightWristRelYPct
                BodyFeatureKind.WRIST_SPREAD -> kf.rightWristSpreadPct
                BodyFeatureKind.ANKLE_VERTICAL -> kf.rightAnkleRelYPct
                else -> null
            }
            val okConf = kf.confidence >= MIN_POINT_CONFIDENCE
            val lOk = okConf && lVal != null
            val rOk = okConf && rVal != null
            if (lOk) {
                leftByFrame[i] = SideSample(i, kf.timestampMs, lVal!!, kf.confidence, kf.anchorX, kf.anchorY, kf.torsoScale, kf.used3D)
                nL++
                confSumL += kf.confidence
            }
            if (rOk) {
                rightByFrame[i] = SideSample(i, kf.timestampMs, rVal!!, kf.confidence, kf.anchorX, kf.anchorY, kf.torsoScale, kf.used3D)
                nR++
                confSumR += kf.confidence
            }
            if (!lOk && !rOk) lowConf++
        }

        return resolveBilateralSeries(
            leftByFrame = leftByFrame,
            rightByFrame = rightByFrame,
            n = n,
            nL = nL,
            nR = nR,
            confSumL = confSumL,
            confSumR = confSumR,
            lowConfFrames = lowConf,
            minActiveSpan = kind.minExcursion * 0.75,
            clampAngle = false
        )
    }

    private fun segmentBuiltSeries(
        built: BuiltSeries,
        pattern: ExercisePattern,
        minRom: Double
    ): List<RepMotionDetail> = when (built) {
        is BuiltSeries.Single -> segmentSmart(built.series, pattern, minRom).reps
        is BuiltSeries.Alternating -> {
            val leftReps = if (built.left.size >= 4) segmentSmart(built.left, pattern, minRom).reps else emptyList()
            val rightReps = if (built.right.size >= 4) segmentSmart(built.right, pattern, minRom).reps else emptyList()
            (leftReps.map { it.copy(side = "左") } + rightReps.map { it.copy(side = "右") })
                .sortedBy { it.startMs }
                .mapIndexed { idx, rep -> rep.copy(repIndex = idx + 1) }
        }
    }

    private data class IsometricResult(
        val postureLabel: String,
        val holdMs: Long,
        val driftDeg: Double,
        val stabilityScore: Double
    )

    /**
     * 等长保持检测（平板支撑 / 靠墙静蹲 / 悬垂 / 静力举）：
     * 仅在未检出周期往复动作、且持续时间 >= 2s、身体处于非直立发力姿态且保持稳定时触发，
     * 不会把普通直立静止或小幅抖动误判为等长训练。
     */
    private fun detectIsometricHold(
        sorted: List<PoseFrame>,
        kinematics: List<KinematicFrame>
    ): IsometricResult? {
        if (sorted.size < 6) return null
        val totalSpanMs = sorted.last().timestampMs - sorted.first().timestampMs
        if (totalSpanMs < MIN_ISOMETRIC_HOLD_MS) return null

        val torsoTilts = DoubleArray(kinematics.size)
        var torsoN = 0
        val kneeAngles = DoubleArray(sorted.size)
        var kneeN = 0
        val elbowAngles = DoubleArray(sorted.size)
        var elbowN = 0
        val shoulderAngles = DoubleArray(sorted.size)
        var shoulderN = 0

        for (i in sorted.indices) {
            kinematics[i].torsoTiltDeg?.let { torsoTilts[torsoN++] = it }
            val pts = sorted[i].points
            extractChannelAngleSingleFrame(KNEE_CHANNEL, pts)?.let { kneeAngles[kneeN++] = it }
            extractChannelAngleSingleFrame(ELBOW_CHANNEL, pts)?.let { elbowAngles[elbowN++] = it }
            extractChannelAngleSingleFrame(SHOULDER_CHANNEL, pts)?.let { shoulderAngles[shoulderN++] = it }
        }

        val medTorso = if (torsoN >= 6) medianPrefix(torsoTilts, torsoN) else 0.0
        val spanTorso = if (torsoN >= 6) robustSpan(torsoTilts, torsoN) else 99.0
        val medKnee = if (kneeN >= 6) medianPrefix(kneeAngles, kneeN) else 180.0
        val spanKnee = if (kneeN >= 6) robustSpan(kneeAngles, kneeN) else 99.0
        val medElbow = if (elbowN >= 6) medianPrefix(elbowAngles, elbowN) else 180.0
        val spanElbow = if (elbowN >= 6) robustSpan(elbowAngles, elbowN) else 99.0
        val medShoulder = if (shoulderN >= 6) medianPrefix(shoulderAngles, shoulderN) else 0.0
        val spanShoulder = if (shoulderN >= 6) robustSpan(shoulderAngles, shoulderN) else 99.0

        val (postureLabel, engagedPredicate, angleSeries) = when {
            torsoN >= 6 && medTorso >= 48.0 && spanTorso <= 22.0 -> Triple(
                "躯干静态支撑（等长）",
                { i: Int -> (kinematics[i].torsoTiltDeg ?: 0.0) >= 42.0 },
                DoubleArray(sorted.size) { i -> kinematics[i].torsoTiltDeg ?: medTorso }
            )
            kneeN >= 6 && medKnee <= 135.0 && spanKnee <= 22.0 -> Triple(
                "下肢静态静蹲（等长）",
                { i: Int -> (extractChannelAngleSingleFrame(KNEE_CHANNEL, sorted[i].points) ?: 180.0) <= 142.0 },
                DoubleArray(sorted.size) { i -> extractChannelAngleSingleFrame(KNEE_CHANNEL, sorted[i].points) ?: medKnee }
            )
            elbowN >= 6 && medElbow <= 125.0 && spanElbow <= 22.0 -> Triple(
                "上肢静态保持（等长）",
                { i: Int -> (extractChannelAngleSingleFrame(ELBOW_CHANNEL, sorted[i].points) ?: 180.0) <= 132.0 },
                DoubleArray(sorted.size) { i -> extractChannelAngleSingleFrame(ELBOW_CHANNEL, sorted[i].points) ?: medElbow }
            )
            shoulderN >= 6 && medShoulder >= 75.0 && spanShoulder <= 22.0 -> Triple(
                "肩部静态保持（等长）",
                { i: Int -> (extractChannelAngleSingleFrame(SHOULDER_CHANNEL, sorted[i].points) ?: 0.0) >= 65.0 },
                DoubleArray(sorted.size) { i -> extractChannelAngleSingleFrame(SHOULDER_CHANNEL, sorted[i].points) ?: medShoulder }
            )
            else -> return null
        }

        // 查找最长连续发力保持区间
        var bestStart = -1
        var bestEnd = -1
        var bestDur = 0L
        var curStart = -1
        for (i in sorted.indices) {
            if (i > 0 && sorted[i].timestampMs - sorted[i - 1].timestampMs > 600) curStart = -1
            if (engagedPredicate(i) && kinematics[i].confidence >= RELIABLE_CONFIDENCE) {
                if (curStart < 0) curStart = i
                val dur = sorted[i].timestampMs - sorted[curStart].timestampMs
                if (dur > bestDur) {
                    bestDur = dur
                    bestStart = curStart
                    bestEnd = i
                }
            } else {
                curStart = -1
            }
        }
        if (bestStart < 0 || bestDur < MIN_ISOMETRIC_HOLD_MS || bestEnd - bestStart < 4) return null

        val segLen = bestEnd - bestStart + 1
        val edgeCount = max(1, segLen / 5)
        var firstSum = 0.0
        var lastSum = 0.0
        for (k in 0 until edgeCount) {
            firstSum += angleSeries[bestStart + k]
            lastSum += angleSeries[bestEnd - k]
        }
        val driftDeg = abs(lastSum / edgeCount - firstSum / edgeCount)

        // 计算保持期抖动稳定性
        var jitterSum = 0.0
        var jitterCnt = 0
        for (i in bestStart + 1 until bestEnd) {
            val prev = kinematics[i - 1]
            val cur = kinematics[i]
            val next = kinematics[i + 1]
            val scale = cur.torsoScale.coerceAtLeast(0.08)
            val predX = (prev.anchorX + next.anchorX) * 0.5
            val predY = (prev.anchorY + next.anchorY) * 0.5
            jitterSum += hypot(cur.anchorX - predX, cur.anchorY - predY) / scale
            jitterCnt++
        }
        val meanJitter = if (jitterCnt > 0) jitterSum / jitterCnt else 0.0
        val stability = (100.0 - driftDeg * 2.4 - meanJitter * 220.0).coerceIn(0.0, 100.0)
        return IsometricResult(postureLabel, bestDur, driftDeg, stability)
    }

    private fun computeBilateralSymmetry(
        built: BuiltSeries,
        reps: List<RepMotionDetail>
    ): Double? {
        if (reps.isEmpty()) return null
        return built.bilateralSymmetry
    }

    private fun buildBiomechanicalCues(
        movementType: MovementType,
        driverLabel: String,
        romConsistency: Double?,
        symmetry: Double?,
        fatigue: FatigueTrend?,
        isometric: IsometricResult?
    ): List<String> = buildList {
        if (isometric != null) {
            val sec = String.format(java.util.Locale.US, "%.1fs", isometric.holdMs / 1000.0)
            add("检测到 $driverLabel $sec，姿态漂移 ${isometric.driftDeg.roundToInt()}°")
            return@buildList
        }
        if (movementType == MovementType.CYCLIC_COMPOUND) {
            add("上下肢均有活动，重点观察$driverLabel")
        }
        if (symmetry != null) {
            when {
                symmetry >= 90.0 -> add("左右幅度对称度 ${symmetry.roundToInt()}%，两侧动作幅度接近")
                symmetry < 80.0 -> add("左右幅度对称度 ${symmetry.roundToInt()}%，存在明显单侧偏置或视角偏斜")
            }
        }
        if (romConsistency != null && romConsistency < 82.0) {
            add("组内幅度一致性 ${romConsistency.roundToInt()}%，各次行程深浅波动较大")
        }
        if (fatigue != null && (fatigue.concentricSlowdownPct >= 20.0 || fatigue.romDropPct >= 12.0)) {
            add(fatigue.summary)
        }
    }

    /** 供回放叠加与主体筛选快速提取单帧角度（无全量报告分配）。 */
    fun extractAngleDeg(pattern: ExercisePattern, points: Map<PoseJoint, PosePoint>): Double? {
        val channel = when (pattern) {
            ExercisePattern.SQUAT -> KNEE_CHANNEL
            ExercisePattern.PUSHUP, ExercisePattern.BICEPS_CURL, ExercisePattern.PRESS, ExercisePattern.PULL -> ELBOW_CHANNEL
            ExercisePattern.HINGE_DEADLIFT -> HIP_CHANNEL
            ExercisePattern.LATERAL_RAISE -> SHOULDER_CHANNEL
            ExercisePattern.GENERAL -> {
                for (ch in ALL_CHANNELS) {
                    val v = extractChannelAngleSingleFrame(ch, points)
                    if (v != null) return v
                }
                return null
            }
        }
        return extractChannelAngleSingleFrame(channel, points)
    }

    /** 供主体追踪计算任意动作下的多关节综合活动幅度（上肢/下肢均生效）。 */
    internal fun maxMultiJointRange(pattern: ExercisePattern, poses: List<Map<PoseJoint, PosePoint>>): Double {
        if (poses.size < 4) return 0.0
        val channels = if (pattern == ExercisePattern.GENERAL) ALL_CHANNELS else listOf(channelFor(pattern))
        var best = 0.0
        for (ch in channels) {
            val lList = DoubleArray(poses.size)
            val rList = DoubleArray(poses.size)
            var ln = 0
            var rn = 0
            for (i in poses.indices) {
                val p = poses[i]
                extractSideAngleOnly(p, ch.left)?.let { lList[ln++] = it }
                extractSideAngleOnly(p, ch.right)?.let { rList[rn++] = it }
            }
            if (ln >= 4) best = max(best, robustSpan(lList, ln))
            if (rn >= 4) best = max(best, robustSpan(rList, rn))
        }
        return best
    }

    internal fun jointAngleDegrees(a: PosePoint, b: PosePoint, c: PosePoint): Double? {
        return if (a.hasWorld3D && b.hasWorld3D && c.hasWorld3D) {
            angle3DDegrees(a, b, c)
        } else {
            angle2DDegrees(a, b, c)
        }
    }

    private fun angle2DDegrees(a: PosePoint, b: PosePoint, c: PosePoint): Double? {
        val bax = (a.x - b.x).toDouble() * b.aspect
        val bay = (a.y - b.y).toDouble()
        val bcx = (c.x - b.x).toDouble() * b.aspect
        val bcy = (c.y - b.y).toDouble()
        val mag1 = hypot(bax, bay)
        val mag2 = hypot(bcx, bcy)
        if (mag1 < 1e-4 || mag2 < 1e-4) return null
        val cos = ((bax * bcx + bay * bcy) / (mag1 * mag2)).coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(cos))
    }

    private fun angle3DDegrees(a: PosePoint, b: PosePoint, c: PosePoint): Double? {
        val bax = (a.wx - b.wx).toDouble()
        val bay = (a.wy - b.wy).toDouble()
        val baz = (a.wz - b.wz).toDouble()
        val bcx = (c.wx - b.wx).toDouble()
        val bcy = (c.wy - b.wy).toDouble()
        val bcz = (c.wz - b.wz).toDouble()
        val mag1 = sqrt(bax * bax + bay * bay + baz * baz)
        val mag2 = sqrt(bcx * bcx + bcy * bcy + bcz * bcz)
        if (mag1 < 1e-4 || mag2 < 1e-4) return angle2DDegrees(a, b, c)
        val cos = ((bax * bcx + bay * bcy + baz * bcz) / (mag1 * mag2)).coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(cos))
    }

    private fun channelFor(pattern: ExercisePattern): ChannelSpec = when (pattern) {
        ExercisePattern.SQUAT -> KNEE_CHANNEL
        ExercisePattern.PUSHUP, ExercisePattern.BICEPS_CURL, ExercisePattern.PRESS, ExercisePattern.PULL -> ELBOW_CHANNEL
        ExercisePattern.HINGE_DEADLIFT -> HIP_CHANNEL
        ExercisePattern.LATERAL_RAISE -> SHOULDER_CHANNEL
        ExercisePattern.GENERAL -> KNEE_CHANNEL
    }

    private fun buildSeriesForChannel(sorted: List<PoseFrame>, channel: ChannelSpec): BuiltSeries {
        val n = sorted.size
        val leftByFrame = arrayOfNulls<SideSample>(n)
        val rightByFrame = arrayOfNulls<SideSample>(n)
        var nL = 0
        var nR = 0
        var confSumL = 0.0
        var confSumR = 0.0
        var lowConfFrames = 0

        for (i in 0 until n) {
            val frame = sorted[i]
            val l = computeSideSample(i, frame.timestampMs, frame.points, channel.left, channel.leftAnchor)
            val r = computeSideSample(i, frame.timestampMs, frame.points, channel.right, channel.rightAnchor)
            val lOk = l != null && l.confidence >= MIN_POINT_CONFIDENCE
            val rOk = r != null && r.confidence >= MIN_POINT_CONFIDENCE
            if (lOk) {
                leftByFrame[i] = l
                nL++
                confSumL += l!!.confidence
            }
            if (rOk) {
                rightByFrame[i] = r
                nR++
                confSumR += r!!.confidence
            }
            if (!lOk && !rOk) lowConfFrames++
        }

        return resolveBilateralSeries(
            leftByFrame = leftByFrame,
            rightByFrame = rightByFrame,
            n = n,
            nL = nL,
            nR = nR,
            confSumL = confSumL,
            confSumR = confSumR,
            lowConfFrames = lowConfFrames,
            minActiveSpan = 20.0,
            clampAngle = true
        )
    }

    private fun resolveBilateralSeries(
        leftByFrame: Array<SideSample?>,
        rightByFrame: Array<SideSample?>,
        n: Int,
        nL: Int,
        nR: Int,
        confSumL: Double,
        confSumR: Double,
        lowConfFrames: Int,
        minActiveSpan: Double,
        clampAngle: Boolean
    ): BuiltSeries {
        if (nL < 4 && nR < 4) {
            val merged = mergeAvailable(leftByFrame, rightByFrame, n)
            return BuiltSeries.Single(buildSignalSeries(merged), lowConfFrames, LateralityMode.SINGLE_CHANNEL, null)
        }
        if (nL < 4) {
            return BuiltSeries.Single(buildSignalSeries(compactSamples(rightByFrame, nR)), lowConfFrames, LateralityMode.SINGLE_CHANNEL, null)
        }
        if (nR < 4) {
            return BuiltSeries.Single(buildSignalSeries(compactSamples(leftByFrame, nL)), lowConfFrames, LateralityMode.SINGLE_CHANNEL, null)
        }

        val leftList = compactSamples(leftByFrame, nL)
        val rightList = compactSamples(rightByFrame, nR)
        val romL = robustSpanOfSamples(leftList)
        val romR = robustSpanOfSamples(rightList)
        val covL = nL.toDouble() / n
        val covR = nR.toDouble() / n
        val meanConfL = confSumL / nL
        val meanConfR = confSumR / nR

        // 1) 单侧动作检测：一侧有明显动作而另一侧基本静止/支撑 -> 锁定发力侧，避免平均导致 ROM 折半
        if (romL >= minActiveSpan && romL >= romR * 2.0 && romR < minActiveSpan * 1.1) {
            return BuiltSeries.Single(buildSignalSeries(leftList), lowConfFrames, LateralityMode.UNILATERAL, null)
        }
        if (romR >= minActiveSpan && romR >= romL * 2.0 && romL < minActiveSpan * 1.1) {
            return BuiltSeries.Single(buildSignalSeries(rightList), lowConfFrames, LateralityMode.UNILATERAL, null)
        }

        // 2) 侧面机位遮挡：近镜头侧覆盖率与置信度显著高于远侧 -> 锁定清晰侧避免远侧跳变
        if (covL >= covR * 1.4 && meanConfL > meanConfR + 0.08 && romL >= minActiveSpan * 0.9) {
            return BuiltSeries.Single(buildSignalSeries(leftList), lowConfFrames, LateralityMode.SINGLE_CHANNEL, null)
        }
        if (covR >= covL * 1.4 && meanConfR > meanConfL + 0.08 && romR >= minActiveSpan * 0.9) {
            return BuiltSeries.Single(buildSignalSeries(rightList), lowConfFrames, LateralityMode.SINGLE_CHANNEL, null)
        }

        // 计算双侧 ROM 对称度（仅当两侧覆盖率与置信度均足够时才给出真实分数）
        val bilateralSym = if (
            min(covL, covR) >= 0.50 &&
            min(meanConfL, meanConfR) >= RELIABLE_CONFIDENCE &&
            max(romL, romR) >= minActiveSpan
        ) {
            ((min(romL, romR) / max(romL, romR)) * 100.0).coerceIn(0.0, 100.0)
        } else {
            null
        }

        // 3) 两侧均有大幅运动：检查相位相关性区分“同步双侧”与“交替双侧”（如交替弯举/交替弓箭步）
        if (romL >= minActiveSpan && romR >= minActiveSpan) {
            val corr = overlappingCorrelation(leftByFrame, rightByFrame, n)
            if (corr != null && corr < 0.15) {
                val leftSeries = buildSignalSeries(leftList)
                val rightSeries = buildSignalSeries(rightList)
                val display = if (romL >= romR) leftSeries else rightSeries
                return BuiltSeries.Alternating(leftSeries, rightSeries, display, lowConfFrames, bilateralSym)
            }
        }

        // 4) 同步双侧：置信度平方加权融合 + 单侧短暂缺失时中位偏置补偿，彻底消除切侧阶跃
        val fused = fuseBilateralContinuously(leftByFrame, rightByFrame, n, clampAngle)
        return BuiltSeries.Single(buildSignalSeries(fused), lowConfFrames, LateralityMode.BILATERAL_SYNC, bilateralSym)
    }

    private fun compactSamples(arr: Array<SideSample?>, count: Int): List<SideSample> {
        val out = ArrayList<SideSample>(count)
        for (s in arr) if (s != null) out += s
        return out
    }

    private fun mergeAvailable(left: Array<SideSample?>, right: Array<SideSample?>, n: Int): List<SideSample> {
        val out = ArrayList<SideSample>()
        for (i in 0 until n) {
            val l = left[i]
            val r = right[i]
            when {
                l != null && r != null -> out += if (l.confidence >= r.confidence) l else r
                l != null -> out += l
                r != null -> out += r
            }
        }
        return out
    }

    private fun fuseBilateralContinuously(
        left: Array<SideSample?>,
        right: Array<SideSample?>,
        n: Int,
        clampAngle: Boolean
    ): List<SideSample> {
        val diffs = DoubleArray(n)
        var diffCount = 0
        for (i in 0 until n) {
            val l = left[i]
            val r = right[i]
            if (l != null && r != null) {
                diffs[diffCount++] = l.angleDeg - r.angleDeg
            }
        }
        val medianDeltaLR = if (diffCount >= 3) medianPrefix(diffs, diffCount) else 0.0

        val out = ArrayList<SideSample>(n)
        for (i in 0 until n) {
            val l = left[i]
            val r = right[i]
            when {
                l != null && r != null -> {
                    val wL = l.confidence * l.confidence
                    val wR = r.confidence * r.confidence
                    val wSum = (wL + wR).coerceAtLeast(1e-6)
                    out += SideSample(
                        frameIndex = i,
                        timestampMs = l.timestampMs,
                        angleDeg = (wL * l.angleDeg + wR * r.angleDeg) / wSum,
                        confidence = (l.confidence + r.confidence) * 0.5,
                        anchorX = (wL * l.anchorX + wR * r.anchorX) / wSum,
                        anchorY = (wL * l.anchorY + wR * r.anchorY) / wSum,
                        scale = max(l.scale, r.scale),
                        used3D = l.used3D && r.used3D
                    )
                }
                l != null -> {
                    val v = l.angleDeg - 0.5 * medianDeltaLR
                    out += l.copy(angleDeg = if (clampAngle) v.coerceIn(0.0, 180.0) else v)
                }
                r != null -> {
                    val v = r.angleDeg + 0.5 * medianDeltaLR
                    out += r.copy(angleDeg = if (clampAngle) v.coerceIn(0.0, 180.0) else v)
                }
            }
        }
        return out
    }

    private fun overlappingCorrelation(
        left: Array<SideSample?>,
        right: Array<SideSample?>,
        n: Int
    ): Double? {
        var count = 0
        var sumL = 0.0
        var sumR = 0.0
        for (i in 0 until n) {
            val l = left[i] ?: continue
            val r = right[i] ?: continue
            count++
            sumL += l.angleDeg
            sumR += r.angleDeg
        }
        if (count < 6) return null
        val meanL = sumL / count
        val meanR = sumR / count
        var cov = 0.0
        var varL = 0.0
        var varR = 0.0
        for (i in 0 until n) {
            val l = left[i] ?: continue
            val r = right[i] ?: continue
            val dl = l.angleDeg - meanL
            val dr = r.angleDeg - meanR
            cov += dl * dr
            varL += dl * dl
            varR += dr * dr
        }
        val denom = sqrt(varL * varR)
        return if (denom < 1e-6) null else (cov / denom).coerceIn(-1.0, 1.0)
    }

    private fun buildSignalSeries(samples: List<SideSample>): SignalSeries {
        val n = samples.size
        val ts = LongArray(n)
        val raw = DoubleArray(n)
        val confs = DoubleArray(n)
        val ax = DoubleArray(n)
        val ay = DoubleArray(n)
        val scales = DoubleArray(n)
        var used3DCount = 0

        for (i in 0 until n) {
            val s = samples[i]
            ts[i] = s.timestampMs
            raw[i] = s.angleDeg
            confs[i] = s.confidence
            ax[i] = s.anchorX
            ay[i] = s.anchorY
            scales[i] = s.scale
            if (s.used3D) used3DCount++
        }

        val despiked = removeSingleFrameSpikes(ts, raw)
        val smoothed = gaussianSmooth(ts, despiked)
        return SignalSeries(ts, despiked, smoothed, confs, ax, ay, scales, used3DCount)
    }

    private fun removeSingleFrameSpikes(ts: LongArray, raw: DoubleArray): DoubleArray {
        val n = raw.size
        if (n < 3) return raw.copyOf()
        val out = raw.copyOf()
        for (i in 1 until n - 1) {
            val prev = out[i - 1]
            val cur = raw[i]
            val next = raw[i + 1]
            val dLeft = abs(cur - prev)
            val dRight = abs(cur - next)
            val neighborGap = abs(next - prev)
            val dtLeft = (ts[i] - ts[i - 1]).coerceAtLeast(16L)
            val dtRight = (ts[i + 1] - ts[i]).coerceAtLeast(16L)
            val minJump = min(dLeft, dRight)
            val isOppositeJump = (cur - prev) * (cur - next) > 0.0
            val impossibleSpeed = (dLeft / dtLeft) > 0.35 && (dRight / dtRight) > 0.35
            if (isOppositeJump && minJump >= 22.0 && (neighborGap < minJump * 0.55 || impossibleSpeed)) {
                val totalDt = (ts[i + 1] - ts[i - 1]).coerceAtLeast(1L).toDouble()
                val frac = (ts[i] - ts[i - 1]).toDouble() / totalDt
                out[i] = prev + (next - prev) * frac
            }
        }
        return out
    }

    private fun gaussianSmooth(ts: LongArray, values: DoubleArray): DoubleArray {
        val n = values.size
        if (n < 3) return values.copyOf()
        val out = DoubleArray(n)
        val invTwoSigmaSq = 1.0 / (2.0 * GAUSS_SIGMA_MS * GAUSS_SIGMA_MS)
        for (i in 0 until n) {
            val ti = ts[i]
            var wSum = 1.0
            var vSum = values[i]
            var j = i - 1
            while (j >= 0 && ti - ts[j] <= GAUSS_RADIUS_MS) {
                val dt = (ti - ts[j]).toDouble()
                val w = exp(-dt * dt * invTwoSigmaSq)
                wSum += w
                vSum += w * values[j]
                j--
            }
            j = i + 1
            while (j < n && ts[j] - ti <= GAUSS_RADIUS_MS) {
                val dt = (ts[j] - ti).toDouble()
                val w = exp(-dt * dt * invTwoSigmaSq)
                wSum += w
                vSum += w * values[j]
                j++
            }
            out[i] = vSum / wSum
        }
        return out
    }

    private fun minRomFor(pattern: ExercisePattern): Double = when (pattern) {
        ExercisePattern.LATERAL_RAISE -> 26.0
        ExercisePattern.HINGE_DEADLIFT -> 22.0
        else -> 24.0
    }

    private fun segmentSmart(
        series: SignalSeries,
        pattern: ExercisePattern,
        minRomDeg: Double
    ): PolaritySegmentation {
        return when (pattern) {
            ExercisePattern.SQUAT,
            ExercisePattern.PUSHUP,
            ExercisePattern.BICEPS_CURL,
            ExercisePattern.PULL -> {
                PolaritySegmentation(
                    detectPeak = false,
                    reps = segmentUnidirectional(series, pattern, detectPeak = false, minRomDeg = minRomDeg)
                )
            }
            ExercisePattern.LATERAL_RAISE -> {
                PolaritySegmentation(
                    detectPeak = true,
                    reps = segmentUnidirectional(series, pattern, detectPeak = true, minRomDeg = minRomDeg)
                )
            }
            ExercisePattern.PRESS,
            ExercisePattern.HINGE_DEADLIFT,
            ExercisePattern.GENERAL -> {
                val valleyReps = segmentUnidirectional(series, pattern, detectPeak = false, minRomDeg = minRomDeg)
                val peakReps = segmentUnidirectional(series, pattern, detectPeak = true, minRomDeg = minRomDeg)
                chooseBestPolarity(series, pattern, valleyReps, peakReps)
            }
        }
    }

    private fun chooseBestPolarity(
        series: SignalSeries,
        pattern: ExercisePattern,
        valleyReps: List<RepMotionDetail>,
        peakReps: List<RepMotionDetail>
    ): PolaritySegmentation {
        if (valleyReps.isEmpty() && peakReps.isEmpty()) {
            return PolaritySegmentation(false, emptyList())
        }
        if (peakReps.size > valleyReps.size) {
            return PolaritySegmentation(true, peakReps)
        }
        if (valleyReps.size > peakReps.size) {
            return PolaritySegmentation(false, valleyReps)
        }
        val sortedVals = series.smoothAngles.copyOf().also { it.sort() }
        val p15 = percentileSorted(sortedVals, 0.15)
        val p85 = percentileSorted(sortedVals, 0.85)
        val mid = (p15 + p85) * 0.5
        val firstStartVal = series.smoothAngles.take(min(5, series.size)).average()
        val activeStart = min(valleyReps.first().startIdxFallback(series), peakReps.first().startIdxFallback(series))
        val activeEnd = max(valleyReps.last().endIdxFallback(series), peakReps.last().endIdxFallback(series))
        var activeLow = 0
        var activeHigh = 0
        for (idx in activeStart..activeEnd) {
            if (series.smoothAngles[idx] <= mid) activeLow++ else activeHigh++
        }
        val preferPeak = when (pattern) {
            ExercisePattern.HINGE_DEADLIFT -> firstStartVal < 125.0 || activeLow > activeHigh * 1.15
            ExercisePattern.PRESS -> firstStartVal < 115.0 || activeLow > activeHigh * 1.15
            else -> activeLow > activeHigh * 1.15
        }
        return if (preferPeak) {
            PolaritySegmentation(true, peakReps)
        } else {
            PolaritySegmentation(false, valleyReps)
        }
    }

    private fun RepMotionDetail.startIdxFallback(series: SignalSeries): Int {
        val idx = series.timestamps.binarySearch(startMs)
        return (if (idx >= 0) idx else (-idx - 1)).coerceIn(0, series.size - 1)
    }

    private fun RepMotionDetail.endIdxFallback(series: SignalSeries): Int {
        val idx = series.timestamps.binarySearch(endMs)
        return (if (idx >= 0) idx else (-idx - 1)).coerceIn(0, series.size - 1)
    }

    private data class CandidateValley(
        val turnIdx: Int,
        val turnVal: Double,
        val leftPeakIdx: Int,
        val leftPeakVal: Double,
        val rightPeakIdx: Int,
        val rightPeakVal: Double,
        val prominence: Double,
        val fullSpan: Double
    )

    private fun segmentUnidirectional(
        series: SignalSeries,
        pattern: ExercisePattern,
        detectPeak: Boolean,
        minRomDeg: Double
    ): List<RepMotionDetail> {
        val n = series.size
        if (n < 4) return emptyList()
        val v = DoubleArray(n) { i -> if (detectPeak) -series.smoothAngles[i] else series.smoothAngles[i] }

        // Long idle prefixes can erase a real single rep from the 5–95% span.
        // Local prominence, continuity and return travel are checked below.
        if (v.max() - v.min() < minRomDeg) return emptyList()

        val valleyIndices = IntArray(n)
        var valleyCount = 0
        var i = 1
        while (i < n - 1) {
            if (v[i] <= v[i - 1]) {
                val leftEdge = i
                var rightEdge = i
                while (rightEdge + 1 < n - 1 && abs(v[rightEdge + 1] - v[leftEdge]) <= 1e-6) {
                    rightEdge++
                }
                if (v[leftEdge] < v[leftEdge - 1] && v[rightEdge] < v[rightEdge + 1]) {
                    valleyIndices[valleyCount++] = (leftEdge + rightEdge) / 2
                }
                i = rightEdge + 1
            } else {
                i++
            }
        }
        if (valleyCount == 0) return emptyList()

        val rawCandidates = ArrayList<CandidateValley>(valleyCount)
        val minBaseProm = minRomDeg * 0.65
        for (k in 0 until valleyCount) {
            val idx = valleyIndices[k]
            val valV = v[idx]

            var leftPeakIdx = idx
            var leftPeakVal = valV
            var j = idx - 1
            while (j >= 0 && v[j] >= valV - 1e-6) {
                if (v[j] > leftPeakVal) {
                    leftPeakVal = v[j]
                    leftPeakIdx = j
                }
                j--
            }

            var rightPeakIdx = idx
            var rightPeakVal = valV
            j = idx + 1
            while (j < n && v[j] >= valV - 1e-6) {
                if (v[j] > rightPeakVal) {
                    rightPeakVal = v[j]
                    rightPeakIdx = j
                }
                j++
            }

            val leftDrop = leftPeakVal - valV
            val rightRise = rightPeakVal - valV
            val prominence = min(leftDrop, rightRise)
            val fullSpan = max(leftDrop, rightRise)
            if (prominence >= minBaseProm && fullSpan >= minRomDeg) {
                rawCandidates += CandidateValley(
                    turnIdx = idx,
                    turnVal = valV,
                    leftPeakIdx = leftPeakIdx,
                    leftPeakVal = leftPeakVal,
                    rightPeakIdx = rightPeakIdx,
                    rightPeakVal = rightPeakVal,
                    prominence = prominence,
                    fullSpan = fullSpan
                )
            }
        }
        if (rawCandidates.isEmpty()) return emptyList()

        val promsSorted = DoubleArray(rawCandidates.size) { rawCandidates[it].prominence }.also { it.sort() }
        val typicalProm = percentileSorted(promsSorted, 0.75)
        val adaptiveProm = max(minRomDeg * 0.72, typicalProm * 0.42)

        val filtered = rawCandidates.filter { c ->
            c.prominence >= adaptiveProm &&
                c.prominence >= c.fullSpan * 0.45
        }
        if (filtered.isEmpty()) return emptyList()

        val merged = ArrayList<CandidateValley>(filtered.size)
        for (c in filtered) {
            val prev = merged.lastOrNull()
            if (prev != null && series.timestamps[c.turnIdx] - series.timestamps[prev.turnIdx] < MIN_REP_DURATION_MS) {
                if (c.prominence > prev.prominence) {
                    merged[merged.lastIndex] = c
                }
            } else {
                merged += c
            }
        }

        val reps = ArrayList<RepMotionDetail>(merged.size)
        val separators = IntArray(merged.size + 1)
        separators[0] = merged.first().leftPeakIdx
        for (r in 0 until merged.size - 1) {
            separators[r + 1] = argMax(v, merged[r].turnIdx, merged[r + 1].turnIdx)
        }
        separators[merged.size] = merged.last().rightPeakIdx

        for (r in merged.indices) {
            val c = merged[r]
            val rawStart = separators[r]
            val rawEnd = separators[r + 1]
            val startIdx = trimStartPlateau(series.timestamps, v, rawStart, c.turnIdx)
            val endIdx = trimEndPlateau(series.timestamps, v, c.turnIdx, rawEnd)
            val duration = series.timestamps[endIdx] - series.timestamps[startIdx]
            if (duration < MIN_REP_DURATION_MS || endIdx - startIdx < 4) continue
            // Both halves need observed samples. Never bridge a lost track or a walk across the frame.
            if (c.turnIdx - startIdx < 2 || endIdx - c.turnIdx < 2) continue
            if ((startIdx + 1..endIdx).any { series.timestamps[it] - series.timestamps[it - 1] !in 1L..600L }) continue
            val shift = abs(series.anchorX[endIdx] - series.anchorX[startIdx])
            if (shift > max(0.18, 0.85 * max(series.scales[startIdx], series.scales[endIdx]))) continue
            val outward = v[startIdx] - c.turnVal
            val returning = v[endIdx] - c.turnVal
            if (min(outward, returning) < max(outward, returning) * 0.5) continue

            val rep = buildRepDetail(
                repIndex = reps.size + 1,
                series = series,
                startIdx = startIdx,
                turnIdx = c.turnIdx,
                endIdx = endIdx,
                pattern = pattern,
                detectPeak = detectPeak
            )
            if (rep.romDeg >= minRomDeg) {
                reps += rep
            }
        }
        // Ignore an isolated setup excursion only if a sustained set follows.
        // No fixed lead-in cut. Preserve immediate starts, singles and rests inside a set.
        if (reps.size >= 3) {
            val gap = reps[1].startMs - reps[0].endMs
            val nextGap = reps[2].startMs - reps[1].endMs
            if (gap >= 2200 && gap > 2 * nextGap + 900) {
                return reps.drop(1).mapIndexed { idx, r -> r.copy(repIndex = idx + 1) }
            }
        }
        return reps
    }

    private fun attachSpeed(rep: RepMotionDetail, series: SignalSeries): RepMotionDetail {
        val ts = series.timestamps
        val start = ts.binarySearch(rep.startMs)
        val turn = ts.binarySearch(rep.turnMs)
        val end = ts.binarySearch(rep.endMs)
        if (start < 0 || turn <= start || end <= turn || rep.confidence < RELIABLE_CONFIDENCE) return rep
        // Centred derivative of the smoothed driver in source time, confined to this side/rep.
        // Hide unreliable readings instead of interpolating through occlusions.
        val values = series.smoothAngles
        val trace = ArrayList<MotionSample>(end - start + 1)
        for (i in start..end) {
            val a = max(start, i - 1)
            val b = min(end, i + 1)
            if ((a..b).any { series.confidences[it] < RELIABLE_CONFIDENCE }) continue
            if (ts[i] - ts[a] > 300 || ts[b] - ts[i] > 300 || ts[b] - ts[a] < 40) continue
            val speed = abs(values[b] - values[a]) * 1000 / (ts[b] - ts[a])
            trace += MotionSample(ts[i], values[i], speed)
        }
        val complete = trace.size == end - start + 1
        val distance = abs(values[start] - values[turn]) + abs(values[end] - values[turn])
        return rep.copy(speedTrace = trace, meanSpeed = if (complete) distance * 1000 / (rep.endMs - rep.startMs) else null)
    }

    private fun trimStartPlateau(ts: LongArray, v: DoubleArray, rawStart: Int, turnIdx: Int): Int {
        if (turnIdx - rawStart <= 2) return rawStart
        val peakVal = v[rawStart]
        val drop = peakVal - v[turnIdx]
        val tol = (drop * 0.06).coerceIn(2.0, 5.5)
        val threshold = peakVal - tol
        var lastOnPlateau = rawStart
        for (i in rawStart until turnIdx) {
            if (v[i] >= threshold) {
                lastOnPlateau = i
            }
        }
        val climbTarget = v[turnIdx] + drop * 0.78
        val flatSpeedDegPerMs = 0.015
        var flatStreak = 0
        var velocityStart = lastOnPlateau
        for (i in turnIdx - 1 downTo lastOnPlateau + 1) {
            if (v[i] >= climbTarget) {
                val dt = (ts[i] - ts[i - 1]).coerceAtLeast(16L)
                val speed = abs(v[i] - v[i - 1]) / dt
                if (speed < flatSpeedDegPerMs) {
                    flatStreak++
                    if (flatStreak >= 2) {
                        velocityStart = (i + 1).coerceAtMost(turnIdx - 1)
                        break
                    }
                } else {
                    flatStreak = 0
                }
            }
        }
        return max(lastOnPlateau, velocityStart).coerceIn(rawStart, turnIdx - 1)
    }

    private fun trimEndPlateau(ts: LongArray, v: DoubleArray, turnIdx: Int, rawEnd: Int): Int {
        if (rawEnd - turnIdx <= 2) return rawEnd
        val peakVal = v[rawEnd]
        val rise = peakVal - v[turnIdx]
        val tol = (rise * 0.06).coerceIn(2.0, 5.5)
        val threshold = peakVal - tol
        var firstOnPlateau = rawEnd
        for (i in rawEnd downTo turnIdx + 1) {
            if (v[i] >= threshold) {
                firstOnPlateau = i
            }
        }
        val climbTarget = v[turnIdx] + rise * 0.78
        val flatSpeedDegPerMs = 0.015
        var flatStreak = 0
        var velocityEnd = firstOnPlateau
        for (i in turnIdx + 1 until firstOnPlateau) {
            if (v[i] >= climbTarget) {
                val dt = (ts[i + 1] - ts[i]).coerceAtLeast(16L)
                val speed = abs(v[i + 1] - v[i]) / dt
                if (speed < flatSpeedDegPerMs) {
                    flatStreak++
                    if (flatStreak >= 2) {
                        velocityEnd = (i - 1).coerceAtLeast(turnIdx + 1)
                        break
                    }
                } else {
                    flatStreak = 0
                }
            }
        }
        return min(firstOnPlateau, velocityEnd).coerceIn(turnIdx + 1, rawEnd)
    }

    private fun argMax(v: DoubleArray, from: Int, to: Int): Int {
        var bestIdx = from
        var bestVal = v[from]
        for (i in from + 1..to) {
            if (v[i] > bestVal) {
                bestVal = v[i]
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun buildRepDetail(
        repIndex: Int,
        series: SignalSeries,
        startIdx: Int,
        turnIdx: Int,
        endIdx: Int,
        pattern: ExercisePattern,
        detectPeak: Boolean
    ): RepMotionDetail {
        val angles = series.smoothAngles
        val ts = series.timestamps

        var minAngle = angles[startIdx]
        var maxAngle = angles[startIdx]
        var confSum = 0.0
        var scaleSum = 0.0
        val count = endIdx - startIdx + 1
        for (i in startIdx..endIdx) {
            val a = angles[i]
            if (a < minAngle) minAngle = a
            if (a > maxAngle) maxAngle = a
            confSum += series.confidences[i]
            scaleSum += series.scales[i]
        }
        val rom = (maxAngle - minAngle).coerceAtLeast(0.0)
        val turnAngle = angles[turnIdx]

        val dwellTol = (rom * 0.06).coerceIn(2.5, 6.5)
        val lowSpeedDegPerMs = 0.035
        var dwellLeft = turnIdx
        while (dwellLeft > startIdx && abs(angles[dwellLeft - 1] - turnAngle) <= dwellTol) {
            val dt = (ts[dwellLeft] - ts[dwellLeft - 1]).coerceAtLeast(1L)
            val speed = abs(angles[dwellLeft] - angles[dwellLeft - 1]) / dt
            if (speed > lowSpeedDegPerMs && dwellLeft < turnIdx) break
            dwellLeft--
        }
        var dwellRight = turnIdx
        while (dwellRight < endIdx && abs(angles[dwellRight + 1] - turnAngle) <= dwellTol) {
            val dt = (ts[dwellRight + 1] - ts[dwellRight]).coerceAtLeast(1L)
            val speed = abs(angles[dwellRight + 1] - angles[dwellRight]) / dt
            if (speed > lowSpeedDegPerMs && dwellRight > turnIdx) break
            dwellRight++
        }

        val startMs = ts[startIdx]
        val turnStartMs = ts[dwellLeft]
        val turnMs = ts[turnIdx]
        val turnEndMs = ts[dwellRight]
        val endMs = ts[endIdx]

        val phase1Ms = (turnStartMs - startMs).coerceAtLeast(0L)
        val pauseMs = (turnEndMs - turnStartMs).coerceAtLeast(0L)
        val phase2Ms = (endMs - turnEndMs).coerceAtLeast(0L)

        val effectiveOrder = when {
            pattern == ExercisePattern.HINGE_DEADLIFT && detectPeak -> PhaseOrder.CONCENTRIC_FIRST
            pattern == ExercisePattern.PRESS && detectPeak -> PhaseOrder.CONCENTRIC_FIRST
            else -> pattern.phaseOrder
        }
        val (eccentricMs, concentricMs) = when (effectiveOrder) {
            PhaseOrder.ECCENTRIC_FIRST -> phase1Ms to phase2Ms
            PhaseOrder.CONCENTRIC_FIRST -> phase2Ms to phase1Ms
        }

        val repConf = confSum / count
        val stability = if (repConf >= RELIABLE_CONFIDENCE && count >= 4) {
            computeTrajectoryStability(series, startIdx, turnIdx, endIdx, detectPeak, rom, (scaleSum / count).coerceAtLeast(0.08))
        } else {
            null
        }

        return RepMotionDetail(
            repIndex = repIndex,
            startMs = startMs,
            turnMs = turnMs,
            endMs = endMs,
            eccentricMs = eccentricMs,
            pauseMs = pauseMs,
            concentricMs = concentricMs,
            minAngleDeg = minAngle,
            maxAngleDeg = maxAngle,
            romDeg = rom,
            stabilityScore = stability,
            confidence = repConf,
            isPeakTurn = detectPeak
        )
    }

    private fun computeTrajectoryStability(
        series: SignalSeries,
        startIdx: Int,
        turnIdx: Int,
        endIdx: Int,
        detectPeak: Boolean,
        rom: Double,
        meanScale: Double
    ): Double {
        var jitterSum = 0.0
        var jitterCount = 0
        for (i in startIdx + 1 until endIdx) {
            val dtTotal = (series.timestamps[i + 1] - series.timestamps[i - 1]).coerceAtLeast(1L).toDouble()
            val frac = (series.timestamps[i] - series.timestamps[i - 1]).toDouble() / dtTotal
            val predX = series.anchorX[i - 1] + (series.anchorX[i + 1] - series.anchorX[i - 1]) * frac
            val predY = series.anchorY[i - 1] + (series.anchorY[i + 1] - series.anchorY[i - 1]) * frac
            val dev = hypot(series.anchorX[i] - predX, series.anchorY[i] - predY) / meanScale
            jitterSum += dev
            jitterCount++
        }
        val pathJitter = if (jitterCount > 0) jitterSum / jitterCount else 0.0

        var backtrackDeg = 0.0
        val sign = if (detectPeak) -1.0 else 1.0
        for (i in startIdx + 1..turnIdx) {
            val step = (series.smoothAngles[i] - series.smoothAngles[i - 1]) * sign
            if (step > 1.0) backtrackDeg += step
        }
        for (i in turnIdx + 1..endIdx) {
            val step = (series.smoothAngles[i] - series.smoothAngles[i - 1]) * sign
            if (step < -1.0) backtrackDeg += -step
        }
        val reversalRatio = backtrackDeg / max(rom, 20.0)
        val penalty = pathJitter * 260.0 + reversalRatio * 85.0
        return (100.0 - penalty).coerceIn(0.0, 100.0)
    }

    private fun extractChannelAngleSingleFrame(channel: ChannelSpec, points: Map<PoseJoint, PosePoint>): Double? {
        val l = computeSideSample(0, 0L, points, channel.left, channel.leftAnchor)
        val r = computeSideSample(0, 0L, points, channel.right, channel.rightAnchor)
        val lOk = l != null && l.confidence >= MIN_POINT_CONFIDENCE
        val rOk = r != null && r.confidence >= MIN_POINT_CONFIDENCE
        return when {
            lOk && rOk -> {
                val wL = l!!.confidence * l.confidence
                val wR = r!!.confidence * r.confidence
                (wL * l.angleDeg + wR * r.angleDeg) / (wL + wR)
            }
            lOk -> l!!.angleDeg
            rOk -> r!!.angleDeg
            l != null && r != null -> if (l.confidence >= r.confidence) l.angleDeg else r.angleDeg
            l != null -> l.angleDeg
            else -> r?.angleDeg
        }
    }

    private fun extractSideAngleOnly(points: Map<PoseJoint, PosePoint>, triplet: JointTriplet): Double? {
        val a = points[triplet.a] ?: return null
        val b = points[triplet.b] ?: return null
        val c = points[triplet.c] ?: return null
        if (min(a.confidence, min(b.confidence, c.confidence)) < MIN_POINT_CONFIDENCE) return null
        return jointAngleDegrees(a, b, c)
    }

    private fun computeSideSample(
        frameIndex: Int,
        timestampMs: Long,
        points: Map<PoseJoint, PosePoint>,
        triplet: JointTriplet,
        anchorJoint: PoseJoint
    ): SideSample? {
        val a = points[triplet.a] ?: return null
        val b = points[triplet.b] ?: return null
        val c = points[triplet.c] ?: return null
        val conf = min(a.confidence, min(b.confidence, c.confidence)).toDouble()
        val used3D = a.hasWorld3D && b.hasWorld3D && c.hasWorld3D
        val angle = jointAngleDegrees(a, b, c) ?: return null
        val scale = hypot((a.x - b.x).toDouble() * b.aspect, (a.y - b.y).toDouble()).coerceAtLeast(0.05)
        val anchor = points[anchorJoint] ?: b
        return SideSample(
            frameIndex = frameIndex,
            timestampMs = timestampMs,
            angleDeg = angle,
            confidence = conf,
            anchorX = anchor.x.toDouble() * b.aspect,
            anchorY = anchor.y.toDouble(),
            scale = scale,
            used3D = used3D
        )
    }

    private fun hasClippedEdge(points: Map<PoseJoint, PosePoint>): Boolean {
        var count = 0
        for (p in points.values) {
            if (p.confidence >= MIN_POINT_CONFIDENCE &&
                (p.x < 0.02f || p.x > 0.98f || p.y < 0.02f || p.y > 0.98f)
            ) {
                count++
                if (count >= 2) return true
            }
        }
        return false
    }

    private fun isSortedByTime(frames: List<PoseFrame>): Boolean {
        for (i in 1 until frames.size) {
            if (frames[i].timestampMs < frames[i - 1].timestampMs) return false
        }
        return true
    }

    private fun robustSpan(values: DoubleArray, length: Int): Double {
        if (length < 2) return 0.0
        val copy = values.copyOf(length).also { it.sort() }
        return percentileSorted(copy, 0.95) - percentileSorted(copy, 0.05)
    }

    private fun robustSpanOfSamples(samples: List<SideSample>): Double {
        if (samples.size < 2) return 0.0
        val arr = DoubleArray(samples.size) { samples[it].angleDeg }.also { it.sort() }
        return percentileSorted(arr, 0.95) - percentileSorted(arr, 0.05)
    }

    private fun medianPrefix(values: DoubleArray, length: Int): Double {
        if (length == 0) return 0.0
        val copy = values.copyOf(length).also { it.sort() }
        val mid = length / 2
        return if (length % 2 == 1) copy[mid] else (copy[mid - 1] + copy[mid]) * 0.5
    }

    private fun percentileSorted(sorted: DoubleArray, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val pos = p.coerceIn(0.0, 1.0) * (sorted.size - 1)
        val lo = pos.toInt()
        val hi = min(lo + 1, sorted.lastIndex)
        val frac = pos - lo
        return sorted[lo] + (sorted[hi] - sorted[lo]) * frac
    }

    private fun meanOf(values: DoubleArray): Double {
        if (values.isEmpty()) return 0.0
        var sum = 0.0
        for (v in values) sum += v
        return sum / values.size
    }

    private fun toAnglePairs(series: SignalSeries): List<Pair<Long, Double>> {
        val out = ArrayList<Pair<Long, Double>>(series.size)
        for (i in 0 until series.size) {
            out += series.timestamps[i] to series.smoothAngles[i]
        }
        return out
    }

    private fun Double.roundToLongSafe(): Long = if (isNaN()) 0L else round(this).toLong()
}
