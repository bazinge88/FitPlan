package com.suyi.fit.domain

import com.suyi.fit.data.entity.LoggedSetEntity
import kotlin.math.abs
import kotlin.math.max

/**
 * 智能负重推荐类型：
 * 默认稳固保守，只在连续达标或显著超额时才给出小幅进阶建议，避免贸然试重。
 */
enum class RecommendationKind {
    SAME_SESSION_CONTINUE,
    MAINTAIN,
    PROGRESS_UP,
    TEMPLATE_DEFAULT,
    NONE
}

data class WeightRecommendation(
    val slotId: String,
    val weightKg: Double?,
    val suggestedUpKg: Double? = null,
    val stepKg: Double? = null,
    val kind: RecommendationKind,
    val reason: String? = null
)

/**
 * 保守双渐进（Conservative Double Progression）纯函数推荐引擎。
 *
 * 设计原则：
 * 1. 本次训练已做过该动作 → 直接延续本次上一组工作重量（解决超级组轮转/多轮回退旧值痛点）；
 * 2. 本次首组 → 取最近一次历史训练的"主力工作重量"（众数优先，抗首组试重与末组力竭降重干扰）；
 * 3. 绝不贸然加重量：仅在 WEIGHT_REPS、距上次 <= 21 天、且满足以下之一时给出小幅进阶选项：
 *    - 连续 2 次历史在同主力重量上均完成至少目标轮数且每组打满目标次数上限；
 *    - 单次历史在同主力重量上每组达标且平均次数超出目标上限 >= 2 次（明显已偏轻）。
 * 4. 进阶步进优先贴合该动作历史真实升级档位（如哑铃 2kg 档 / 插片 2.5kg 档），无样本时保守取 +1kg (<12kg) 或 +2.5kg。
 * 5. `weightKg` 始终填稳妥主力重量，`suggestedUpKg` 单独提供一键采纳，杜绝未看清误记。
 */
object WeightRecommender {

    private const val STALE_DAYS = 21L
    private const val DAY_MS = 86_400_000L
    private const val WEIGHT_EPS = 0.1

    /**
     * @param currentSessionSets 当前会话中该动作已完成的正式工作组（时间正序）
     * @param historySessions 排除当前会话后，按时间倒序排列的历史会话组列表（每个子列表为同一会话内时间正序）
     */
    fun recommend(
        slot: PlanSlot,
        block: PlanBlock,
        currentSessionSets: List<LoggedSetEntity>,
        historySessions: List<List<LoggedSetEntity>>,
        nowWallMs: Long
    ): WeightRecommendation {
        val currentWeighted = currentSessionSets.filter { !it.isWarmup && it.actualWeightKg != null }
        if (currentWeighted.isNotEmpty()) {
            val lastWeight = Invariants.snapHalfKg(currentWeighted.last().actualWeightKg!!)
            return WeightRecommendation(
                slotId = slot.id,
                weightKg = lastWeight,
                kind = RecommendationKind.SAME_SESSION_CONTINUE,
                reason = "延续本次上组 ${Invariants.formatWeight(lastWeight)}kg"
            )
        }

        val weightedHistory = historySessions
            .map { sets -> sets.filter { !it.isWarmup && it.actualWeightKg != null } }
            .filter { it.isNotEmpty() }

        if (weightedHistory.isEmpty()) {
            val hasUnweightedHistory = historySessions.any { sets -> sets.any { !it.isWarmup } }
            // 纯自重动作且已有自重历史时，不强塞重量
            if (hasUnweightedHistory && slot.targetWeightKg == null && slot.latestWeightKg == null) {
                return WeightRecommendation(slotId = slot.id, weightKg = null, kind = RecommendationKind.NONE)
            }
            val fallback = (slot.latestWeightKg ?: slot.targetWeightKg)
                ?.let { Invariants.snapHalfKg(it) }
            return if (fallback != null) {
                WeightRecommendation(
                    slotId = slot.id,
                    weightKg = fallback,
                    kind = RecommendationKind.TEMPLATE_DEFAULT,
                    reason = "按计划默认 ${Invariants.formatWeight(fallback)}kg"
                )
            } else {
                WeightRecommendation(slotId = slot.id, weightKg = null, kind = RecommendationKind.NONE)
            }
        }

        val lastSession = weightedHistory.first()
        val baseWeight = primaryWorkingWeight(lastSession, slot.repsMin)
        val lastAt = lastSession.maxOf { it.completedAt }
        val daysSinceLast = ((nowWallMs - lastAt) / DAY_MS).coerceAtLeast(0L)

        // 非负重次数类动作（等长保持 / 距离搬运）仅稳妥沿用历史主力附加负重，不自动催加负重
        if (slot.metric != MetricType.WEIGHT_REPS) {
            return WeightRecommendation(
                slotId = slot.id,
                weightKg = baseWeight,
                kind = RecommendationKind.MAINTAIN,
                reason = "沿用上次主力 ${Invariants.formatWeight(baseWeight)}kg"
            )
        }

        if (daysSinceLast > STALE_DAYS) {
            return WeightRecommendation(
                slotId = slot.id,
                weightKg = baseWeight,
                kind = RecommendationKind.MAINTAIN,
                reason = "距上次 ${daysSinceLast} 天 · 先用 ${Invariants.formatWeight(baseWeight)}kg 找回手感"
            )
        }

        val targetUpper = targetUpperReps(slot)
        val requiredSets = if (block.roundsMin <= 1) 1 else max(2, block.roundsMin)

        if (targetUpper != null && targetUpper > 0) {
            val lastAtBase = setsAtWeight(lastSession, baseWeight)
            val lastSolid = isSolidClear(lastAtBase, requiredSets, targetUpper)
            val lastAvgRpe = averageRpe(lastAtBase)

            // RPE 自动调节：上次打满但接近力竭 → 不催加重，先守住
            if (lastSolid && lastAvgRpe != null && lastAvgRpe >= 9.0) {
                return WeightRecommendation(
                    slotId = slot.id,
                    weightKg = baseWeight,
                    kind = RecommendationKind.MAINTAIN,
                    reason = "上次打满但接近力竭（RPE " + formatRpe(lastAvgRpe) + "），先守住 " +
                        Invariants.formatWeight(baseWeight) + "kg"
                )
            }

            if (lastSolid) {
                val avgReps = lastAtBase.mapNotNull { it.actualReps }.average()
                val hugeBreakout = avgReps >= targetUpper + 2.0
                val easySession = lastAvgRpe != null && lastAvgRpe <= 7.0

                val prevSession = weightedHistory.getOrNull(1)
                val prevSolidSameWeight = prevSession != null &&
                    abs(primaryWorkingWeight(prevSession, slot.repsMin) - baseWeight) <= WEIGHT_EPS &&
                    isSolidClear(setsAtWeight(prevSession, baseWeight), requiredSets, targetUpper)

                if (prevSolidSameWeight || hugeBreakout || easySession) {
                    val step = computeStepKg(baseWeight, weightedHistory)
                    val nextWeight = Invariants.clampWeightKg(Invariants.snapHalfKg(baseWeight + step))
                    if (nextWeight != null && nextWeight > baseWeight + WEIGHT_EPS) {
                        val reason = when {
                            easySession && !prevSolidSameWeight && !hugeBreakout ->
                                "上次打满且仍轻松（RPE " + formatRpe(lastAvgRpe) + "），可小幅进阶"
                            prevSolidSameWeight ->
                                "近 2 次 " + Invariants.formatWeight(baseWeight) + "kg 均稳满 " + targetUpper + " 次"
                            else -> {
                                val avgStr = if (avgReps == avgReps.toLong().toDouble()) avgReps.toLong().toString()
                                else String.format(java.util.Locale.US, "%.1f", avgReps)
                                "上次均打 " + avgStr + " 次（目标上限 " + targetUpper + " 次）"
                            }
                        }
                        return WeightRecommendation(
                            slotId = slot.id,
                            weightKg = baseWeight,
                            suggestedUpKg = nextWeight,
                            stepKg = step,
                            kind = RecommendationKind.PROGRESS_UP,
                            reason = reason
                        )
                    }
                }
            }

            // 连续 2 次同重量未达目标下限 → 给减重提示（仅建议，不改默认重量）
            val repsFloor = slot.repsMin ?: 0
            if (repsFloor > 0 && lastAtBase.isNotEmpty()) {
                val lastFailed = lastAtBase.count { (it.actualReps ?: 0) < repsFloor } >= requiredSets
                val prevSession = weightedHistory.getOrNull(1)
                val prevFailed = prevSession != null &&
                    abs(primaryWorkingWeight(prevSession, slot.repsMin) - baseWeight) <= WEIGHT_EPS &&
                    setsAtWeight(prevSession, baseWeight).count { (it.actualReps ?: 0) < repsFloor } >= requiredSets
                if (lastFailed && prevFailed) {
                    return WeightRecommendation(
                        slotId = slot.id,
                        weightKg = baseWeight,
                        kind = RecommendationKind.MAINTAIN,
                        reason = "连续 2 次未打满目标下限，可减重 5–10% 找回动作质量"
                    )
                }
            }
        }

        return WeightRecommendation(
            slotId = slot.id,
            weightKg = baseWeight,
            kind = RecommendationKind.MAINTAIN,
            reason = "稳固上次主力 ${Invariants.formatWeight(baseWeight)}kg"
        )
    }

    /**
     * 按时间倒序将同动作的原始工作组列表拆分为：
     * - 当前会话的工作组（时间正序）
     * - 历史各会话的工作组列表（会话按最新时间倒序，会话内时间正序）
     */
    fun partitionBySession(
        recentWorkingSetsDesc: List<LoggedSetEntity>,
        currentSessionId: String?,
        maxHistorySessions: Int = 6
    ): Pair<List<LoggedSetEntity>, List<List<LoggedSetEntity>>> {
        val current = mutableListOf<LoggedSetEntity>()
        val historyMap = LinkedHashMap<String, MutableList<LoggedSetEntity>>()
        for (set in recentWorkingSetsDesc) {
            if (set.isWarmup) continue
            if (currentSessionId != null && set.sessionId == currentSessionId) {
                current += set
            } else {
                val bucket = historyMap[set.sessionId]
                if (bucket != null) {
                    bucket += set
                } else if (historyMap.size < maxHistorySessions) {
                    historyMap[set.sessionId] = mutableListOf(set)
                }
            }
        }
        val currentAsc = current.asReversed()
        val historyDescSessions = historyMap.values.map { it.asReversed() }
        return currentAsc to historyDescSessions
    }

    /**
     * 计算单次训练的主力工作重量：
     * 1. 频次最高者胜出（例如 26/26/20 -> 26，屏蔽末组力竭降重）；
     * 2. 同频次时，优先在目标下限内打满的重量，其次取较高者（屏蔽首组轻重试探）。
     */
    internal fun primaryWorkingWeight(sets: List<LoggedSetEntity>, repsMin: Int?): Double {
        val grouped = sets.groupBy { Invariants.snapHalfKg(it.actualWeightKg!!) }
        val minTarget = repsMin ?: 1
        return grouped.entries.maxWith(
            compareBy<Map.Entry<Double, List<LoggedSetEntity>>> { it.value.size }
                .thenBy { entry -> entry.value.count { (it.actualReps ?: 0) >= minTarget } }
                .thenBy { it.key }
        ).key
    }

    private fun targetUpperReps(slot: PlanSlot): Int? = when {
        slot.isCluster -> slot.clusterTotalReps
        slot.repsMax != null -> slot.repsMax
        else -> slot.repsMin
    }

    private fun setsAtWeight(sets: List<LoggedSetEntity>, weightKg: Double): List<LoggedSetEntity> =
        sets.filter { abs(Invariants.snapHalfKg(it.actualWeightKg!!) - weightKg) <= WEIGHT_EPS }

    private fun averageRpe(sets: List<LoggedSetEntity>): Double? {
        val values = sets.mapNotNull { it.rpe }
        if (values.isEmpty()) return null
        return values.average()
    }

    private fun formatRpe(value: Double): String =
        if (abs(value - value.toLong()) < 0.05) value.toLong().toString()
        else String.format(java.util.Locale.US, "%.1f", value)

    private fun isSolidClear(sets: List<LoggedSetEntity>, requiredSets: Int, targetUpper: Int): Boolean {
        if (sets.size < requiredSets) return false
        val repsList = sets.mapNotNull { it.actualReps }
        if (repsList.size < requiredSets) return false
        return repsList.all { it >= targetUpper }
    }

    /**
     * 推断贴合器材的保守加重步进：
     * 若历史中该动作曾出现 1.0..5.0kg 之间的真实重量间隔，优先采用最小正向间隔（如哑铃 2kg 档、插片 2.5kg 档）；
     * 否则按基础重量保守取 +1kg (<12kg) 或 +2.5kg。
     */
    private fun computeStepKg(baseKg: Double, weightedHistory: List<List<LoggedSetEntity>>): Double {
        val distinctWeights = weightedHistory
            .flatten()
            .mapNotNull { it.actualWeightKg }
            .map { Invariants.snapHalfKg(it) }
            .distinct()
            .sorted()

        var learnedStep: Double? = null
        for (i in 1 until distinctWeights.size) {
            val diff = Invariants.snapHalfKg(distinctWeights[i] - distinctWeights[i - 1])
            if (diff in 1.0..5.0) {
                if (learnedStep == null || diff < learnedStep) {
                    learnedStep = diff
                }
            }
        }
        return learnedStep ?: if (abs(baseKg) < 12.0) 1.0 else 2.5
    }
}
