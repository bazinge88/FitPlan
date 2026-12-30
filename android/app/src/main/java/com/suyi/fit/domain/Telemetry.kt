package com.suyi.fit.domain

/** 曲线单点。所有字段均由 DAO 的单条聚合 SQL 产出。 */
data class ExerciseTelemetryPoint(
    val sessionDate: String,
    val topWeightKg: Double?,
    val estimated1RmKg: Double?,
    val sessionVolumeKg: Double,
    val maxDurationSec: Int?,
    val maxDistanceMeters: Double?,
    val setsBrief: String
)

/** 历史 PR 极值。 */
data class ExercisePrSummary(
    val maxWeightKg: Double?,
    val bestE1RmKg: Double?,
    val maxDurationSec: Int?,
    val maxDistanceMeters: Double?,
    val totalSets: Int,
    val firstAt: Long?,
    val lastAt: Long?
)

data class CalendarDay(
    val day: String,
    val sessionCount: Int,
    val setCount: Int,
    val volumeKg: Double
)

data class SessionTimelineRow(
    val id: String,
    val dayTitle: String,
    val startedAt: Long,
    val finishedAt: Long?,
    val excludedFromStats: Boolean,
    val setCount: Int,
    val volumeKg: Double
)

/** 动作库与 PR 看板行：直接按动作检索全部 PR 与最近训练时间。 */
data class ExerciseLibraryRow(
    val exerciseId: String,
    val name: String,
    val metric: MetricType,
    val laterality: Laterality,
    val totalWorkingSets: Int,
    val maxWeightKg: Double?,
    val bestE1RmKg: Double?,
    val maxDurationSec: Int?,
    val maxDistanceMeters: Double?,
    val lastTrainedAt: Long?,
    val muscleGroup: String = MuscleGroup.OTHER.name
)

/** 周容量柱：一周聚合（周一起始本地日）。 */
data class WeeklyVolumeRow(
    val weekStart: String,
    val volumeKg: Double,
    val sessions: Int,
    val sets: Int
)

/** 训练部位容量分布（近 30 天）。 */
data class MuscleGroupVolumeRow(
    val muscleGroup: String,
    val sets: Int,
    val volumeKg: Double
)

/** 每个训练日最近一次完成训练的时间（用于今日建议）。 */
data class DayLastTrained(
    val dayId: String,
    val lastAt: Long
)

/** 曲线纵轴可选项，随动作 MetricType 自适应。 */
enum class ChartMetric(val label: String, val unit: String) {
    TOP_WEIGHT("最大负重", "kg"),
    E1RM("估算极限", "kg"),
    VOLUME("单次容量", "kg"),
    DURATION("保持秒数", "s"),
    DISTANCE("距离", "m")
}

fun MetricType.defaultChartMetrics(): List<ChartMetric> = when (this) {
    MetricType.WEIGHT_REPS -> listOf(ChartMetric.TOP_WEIGHT, ChartMetric.E1RM, ChartMetric.VOLUME)
    MetricType.ISOMETRIC_SEC -> listOf(ChartMetric.DURATION, ChartMetric.TOP_WEIGHT)
    MetricType.DISTANCE_M -> listOf(ChartMetric.TOP_WEIGHT, ChartMetric.DISTANCE)
}

fun ExerciseTelemetryPoint.valueFor(metric: ChartMetric): Double? = when (metric) {
    ChartMetric.TOP_WEIGHT -> topWeightKg
    ChartMetric.E1RM -> estimated1RmKg
    ChartMetric.VOLUME -> sessionVolumeKg
    ChartMetric.DURATION -> maxDurationSec?.toDouble()
    ChartMetric.DISTANCE -> maxDistanceMeters
}
