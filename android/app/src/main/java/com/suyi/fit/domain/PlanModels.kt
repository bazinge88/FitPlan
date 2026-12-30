package com.suyi.fit.domain

/** 槽位（模板层）的领域视图，UI 与状态机共用。 */
data class PlanSlot(
    val id: String,
    val code: String,
    val exerciseId: String,
    val name: String,
    val metric: MetricType,
    val laterality: Laterality,
    val unitSuffix: String?,
    val targetWeightKg: Double?,
    val latestWeightKg: Double?,
    val repsMin: Int?,
    val repsMax: Int?,
    val clusterPattern: String?,
    val intraRestSec: Int?,
    val durationMin: Int?,
    val durationMax: Int?,
    val distanceMeters: Double?,
    val cueText: String?,
    val finalCueText: String?,
    /** v3：训练部位标签（MuscleGroup.name），用于洞察页分布。 */
    val muscleGroup: String = MuscleGroup.OTHER.name
) {
    /** "4+4" -> [4, 4]；非群聚为空。 */
    val clusterSplits: List<Int> = clusterPattern
        ?.split("+")
        ?.mapNotNull { it.trim().toIntOrNull() }
        ?.takeIf { it.size >= 2 }
        ?: emptyList()

    val isCluster: Boolean get() = clusterSplits.size >= 2

    val clusterTotalReps: Int get() = clusterSplits.sum()

    val targetLabel: String
        get() = when (metric) {
            MetricType.WEIGHT_REPS -> {
                val suffix = unitSuffix ?: ""
                when {
                    clusterPattern != null -> clusterPattern + "次" + suffix
                    repsMin != null && repsMax != null && repsMin != repsMax -> repsMin.toString() + "-" + repsMax + "次" + suffix
                    repsMin != null -> repsMin.toString() + "次" + suffix
                    else -> "记录次数"
                }
            }
            MetricType.ISOMETRIC_SEC -> {
                val suffix = unitSuffix ?: ""
                when {
                    durationMin != null && durationMax != null && durationMin != durationMax ->
                        durationMin.toString() + "-" + durationMax + "秒" + suffix
                    durationMin != null -> durationMin.toString() + "秒" + suffix
                    else -> "计时"
                }
            }
            MetricType.DISTANCE_M -> {
                val suffix = unitSuffix ?: ""
                if (distanceMeters != null) {
                    Invarianceless.formatDistance(distanceMeters) + "米" + suffix
                } else {
                    "记录距离" + suffix
                }
            }
        }
}

/** 距离的紧凑格式化，不引入额外依赖。 */
internal object Invarianceless {
    fun formatDistance(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
}

data class PlanBlock(
    val id: String,
    val type: BlockType,
    val roundsMin: Int,
    val roundsMax: Int,
    val restAfterRoundSec: Int,
    val slots: List<PlanSlot>
) {
    val typeLabel: String
        get() = when (type) {
            BlockType.STRAIGHT -> if (slots.firstOrNull()?.isCluster == true) "群聚组" else "独立组"
            BlockType.SUPERSET -> "超级组"
            BlockType.TRISET -> "三连组"
        }

    val isMultiSlot: Boolean get() = slots.size > 1
}

data class PlanDay(
    val id: String,
    val title: String,
    val subtitle: String,
    val sortOrder: Int,
    val blocks: List<PlanBlock>
) {
    val totalBlocks: Int get() = blocks.size
    val totalSlots: Int get() = blocks.sumOf { it.slots.size }
}
