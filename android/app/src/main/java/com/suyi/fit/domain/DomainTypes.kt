package com.suyi.fit.domain

import androidx.room.TypeConverter

/** 动作的主记录维度。决定纵轴语义与输入控件形态。 */
enum class MetricType { WEIGHT_REPS, ISOMETRIC_SEC, DISTANCE_M }

/** 单侧动作在容量统计时需要 ×2 校准为双侧真实容量。 */
enum class Laterality { BILATERAL, UNILATERAL }

/** 组合形态：独立组 / 超级组 / 三连组。 */
enum class BlockType { STRAIGHT, SUPERSET, TRISET }

enum class SessionStatus { ACTIVE, PAUSED, COMPLETED, ABORTED }

/** 休息类型：群聚微间歇 / 轮次或组间休息。 */
enum class RestKind { INTRA_SET, ROUND_REST }

/** Room 枚举持久化：统一存 name，禁止 ordinal —— 顺序变更不得污染历史。 */
class FitLogConverters {
    @TypeConverter fun metricToString(value: MetricType): String = value.name
    @TypeConverter fun stringToMetric(value: String): MetricType = MetricType.valueOf(value)

    @TypeConverter fun lateralityToString(value: Laterality): String = value.name
    @TypeConverter fun stringToLaterality(value: String): Laterality = Laterality.valueOf(value)

    @TypeConverter fun blockTypeToString(value: BlockType): String = value.name
    @TypeConverter fun stringToBlockType(value: String): BlockType = BlockType.valueOf(value)

    @TypeConverter fun sessionStatusToString(value: SessionStatus): String = value.name
    @TypeConverter fun stringToSessionStatus(value: String): SessionStatus = SessionStatus.valueOf(value)

    @TypeConverter fun restKindToString(value: RestKind?): String? = value?.name
    @TypeConverter fun stringToRestKind(value: String?): RestKind? = value?.let { RestKind.valueOf(it) }
}
