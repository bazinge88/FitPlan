package com.suyi.fit

import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.PlanSlot
import com.suyi.fit.domain.RecommendationKind
import com.suyi.fit.domain.WeightRecommender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeightRecommenderTest {

    private val now = 1_765_700_000_000L
    private val dayMs = 86_400_000L

    private fun slot(
        metric: MetricType = MetricType.WEIGHT_REPS,
        repsMin: Int? = 8,
        repsMax: Int? = 12,
        clusterPattern: String? = null,
        targetWeightKg: Double? = null,
        latestWeightKg: Double? = null
    ) = PlanSlot(
        id = "slot_1",
        code = "A1",
        exerciseId = "ex_1",
        name = "单臂绳索高位下拉",
        metric = metric,
        laterality = Laterality.UNILATERAL,
        unitSuffix = "/侧",
        targetWeightKg = targetWeightKg,
        latestWeightKg = latestWeightKg,
        repsMin = repsMin,
        repsMax = repsMax,
        clusterPattern = clusterPattern,
        intraRestSec = if (clusterPattern != null) 15 else null,
        durationMin = if (metric == MetricType.ISOMETRIC_SEC) 30 else null,
        durationMax = if (metric == MetricType.ISOMETRIC_SEC) 45 else null,
        distanceMeters = if (metric == MetricType.DISTANCE_M) 30.0 else null,
        cueText = null,
        finalCueText = null
    )

    private fun block(roundsMin: Int = 3, roundsMax: Int = 4) = PlanBlock(
        id = "block_1",
        type = BlockType.STRAIGHT,
        roundsMin = roundsMin,
        roundsMax = roundsMax,
        restAfterRoundSec = 90,
        slots = emptyList()
    )

    private fun set(
        sessionId: String,
        weightKg: Double?,
        reps: Int? = 10,
        completedAt: Long = now - 3 * dayMs,
        isWarmup: Boolean = false,
        metric: MetricType = MetricType.WEIGHT_REPS
    ) = LoggedSetEntity(
        id = "set_${sessionId}_${completedAt}_${weightKg}_${reps}",
        sessionId = sessionId,
        exerciseId = "ex_1",
        exerciseNameSnapshot = "单臂绳索高位下拉",
        blockIdSnapshot = "block_1",
        blockLabelSnapshot = "A1",
        blockTypeSnapshot = BlockType.STRAIGHT,
        primaryMetricSnapshot = metric,
        lateralitySnapshot = Laterality.UNILATERAL,
        roundIndex = 0,
        isClusterSet = false,
        clusterSplitsDone = null,
        actualWeightKg = weightKg,
        actualReps = reps,
        actualDurationSec = if (metric == MetricType.ISOMETRIC_SEC) 35 else null,
        actualDistanceMeters = if (metric == MetricType.DISTANCE_M) 30.0 else null,
        isWarmup = isWarmup,
        completedAt = completedAt
    )

    @Test
    fun continuesCurrentSessionWeightAcrossRounds() {
        val rec = WeightRecommender.recommend(
            slot = slot(latestWeightKg = 26.0),
            block = block(),
            currentSessionSets = listOf(set("curr", weightKg = 28.0, reps = 10, completedAt = now - 60_000L)),
            historySessions = listOf(
                listOf(
                    set("h1", 26.0, 12, now - 3 * dayMs),
                    set("h1", 26.0, 12, now - 3 * dayMs + 1000),
                    set("h1", 26.0, 12, now - 3 * dayMs + 2000)
                )
            ),
            nowWallMs = now
        )
        assertEquals(RecommendationKind.SAME_SESSION_CONTINUE, rec.kind)
        assertEquals(28.0, rec.weightKg!!, 1e-6)
        assertNull(rec.suggestedUpKg)
    }

    @Test
    fun primaryWeightIgnoresFinalSetDropSet() {
        // 上次做了 26, 26, 20（末组力竭降重），应推荐主力 26kg 而非 20kg
        val lastSession = listOf(
            set("h1", 26.0, 10, now - 3 * dayMs),
            set("h1", 26.0, 10, now - 3 * dayMs + 1000),
            set("h1", 20.0, 12, now - 3 * dayMs + 2000)
        )
        val rec = WeightRecommender.recommend(
            slot = slot(latestWeightKg = 20.0),
            block = block(),
            currentSessionSets = emptyList(),
            historySessions = listOf(lastSession),
            nowWallMs = now
        )
        assertEquals(RecommendationKind.MAINTAIN, rec.kind)
        assertEquals(26.0, rec.weightKg!!, 1e-6)
        assertNull(rec.suggestedUpKg)
    }

    @Test
    fun singleSessionJustHittingTopRepsDoesNotPushUpgrade() {
        // 仅一次刚好打满 12 次：保守不贸然建议加重
        val lastSession = listOf(
            set("h1", 26.0, 12, now - 3 * dayMs),
            set("h1", 26.0, 12, now - 3 * dayMs + 1000),
            set("h1", 26.0, 12, now - 3 * dayMs + 2000)
        )
        val rec = WeightRecommender.recommend(
            slot = slot(),
            block = block(),
            currentSessionSets = emptyList(),
            historySessions = listOf(lastSession),
            nowWallMs = now
        )
        assertEquals(RecommendationKind.MAINTAIN, rec.kind)
        assertEquals(26.0, rec.weightKg!!, 1e-6)
        assertNull(rec.suggestedUpKg)
    }

    @Test
    fun twoConsecutiveSolidSessionsSuggestConservativeUpgrade() {
        // 连续 2 次 26kg 全部稳满 12 次 -> 仍默认预填 26kg，同时给出 28.5kg (+2.5) 一键采纳
        val s1 = listOf(
            set("h1", 26.0, 12, now - 3 * dayMs),
            set("h1", 26.0, 12, now - 3 * dayMs + 1000),
            set("h1", 26.0, 12, now - 3 * dayMs + 2000)
        )
        val s2 = listOf(
            set("h2", 26.0, 12, now - 7 * dayMs),
            set("h2", 26.0, 12, now - 7 * dayMs + 1000),
            set("h2", 26.0, 12, now - 7 * dayMs + 2000)
        )
        val rec = WeightRecommender.recommend(
            slot = slot(),
            block = block(),
            currentSessionSets = emptyList(),
            historySessions = listOf(s1, s2),
            nowWallMs = now
        )
        assertEquals(RecommendationKind.PROGRESS_UP, rec.kind)
        assertEquals(26.0, rec.weightKg!!, 1e-6)
        assertEquals(28.5, rec.suggestedUpKg!!, 1e-6)
        assertEquals(2.5, rec.stepKg!!, 1e-6)
    }

    @Test
    fun singleSessionBigBreakoutTriggersUpgradeAndLearnsEquipmentStep() {
        // 历史曾从 24 -> 26（器材 2kg 档），且上次 26kg 均打 14 次（超出上限 12 次 +2）-> 推荐 +2kg 到 28kg
        val s1 = listOf(
            set("h1", 26.0, 14, now - 3 * dayMs),
            set("h1", 26.0, 14, now - 3 * dayMs + 1000),
            set("h1", 26.0, 14, now - 3 * dayMs + 2000)
        )
        val s2 = listOf(
            set("h2", 24.0, 12, now - 10 * dayMs),
            set("h2", 24.0, 12, now - 10 * dayMs + 1000),
            set("h2", 24.0, 12, now - 10 * dayMs + 2000)
        )
        val rec = WeightRecommender.recommend(
            slot = slot(),
            block = block(),
            currentSessionSets = emptyList(),
            historySessions = listOf(s1, s2),
            nowWallMs = now
        )
        assertEquals(RecommendationKind.PROGRESS_UP, rec.kind)
        assertEquals(26.0, rec.weightKg!!, 1e-6)
        assertEquals(28.0, rec.suggestedUpKg!!, 1e-6)
        assertEquals(2.0, rec.stepKg!!, 1e-6)
    }

    @Test
    fun staleHistoryOver21DaysSuppressesUpgrade() {
        val s1 = listOf(
            set("h1", 26.0, 15, now - 25 * dayMs - 2000),
            set("h1", 26.0, 15, now - 25 * dayMs - 1000),
            set("h1", 26.0, 15, now - 25 * dayMs)
        )
        val rec = WeightRecommender.recommend(
            slot = slot(),
            block = block(),
            currentSessionSets = emptyList(),
            historySessions = listOf(s1),
            nowWallMs = now
        )
        assertEquals(RecommendationKind.MAINTAIN, rec.kind)
        assertEquals(26.0, rec.weightKg!!, 1e-6)
        assertNull(rec.suggestedUpKg)
        assertTrue(rec.reason!!.contains("25"))
    }

    @Test
    fun lightWeightUsesSmaller1KgStepAndClusterUsesTotalReps() {
        // 轻重量 8kg，群聚 4+4（总目标 8 次），连续 2 次满 8 次 -> 步进 +1kg 到 9kg
        val s1 = listOf(
            set("h1", 8.0, 8, now - 2 * dayMs),
            set("h1", 8.0, 8, now - 2 * dayMs + 1000),
            set("h1", 8.0, 8, now - 2 * dayMs + 2000)
        )
        val s2 = listOf(
            set("h2", 8.0, 8, now - 6 * dayMs),
            set("h2", 8.0, 8, now - 6 * dayMs + 1000),
            set("h2", 8.0, 8, now - 6 * dayMs + 2000)
        )
        val rec = WeightRecommender.recommend(
            slot = slot(repsMin = null, repsMax = null, clusterPattern = "4+4"),
            block = block(roundsMin = 3, roundsMax = 3),
            currentSessionSets = emptyList(),
            historySessions = listOf(s1, s2),
            nowWallMs = now
        )
        assertEquals(RecommendationKind.PROGRESS_UP, rec.kind)
        assertEquals(8.0, rec.weightKg!!, 1e-6)
        assertEquals(9.0, rec.suggestedUpKg!!, 1e-6)
        assertEquals(1.0, rec.stepKg!!, 1e-6)
    }

    @Test
    fun bodyweightAndIsometricBehaveSafely() {
        // 纯自重等长不塞负重
        val isoBodyweight = WeightRecommender.recommend(
            slot = slot(metric = MetricType.ISOMETRIC_SEC, repsMin = null, repsMax = null),
            block = block(),
            currentSessionSets = emptyList(),
            historySessions = listOf(listOf(set("h1", null, null, now - 2 * dayMs, metric = MetricType.ISOMETRIC_SEC))),
            nowWallMs = now
        )
        assertEquals(RecommendationKind.NONE, isoBodyweight.kind)
        assertNull(isoBodyweight.weightKg)

        // 负重农夫走沿用主力负重但不催加重
        val carryWeighted = WeightRecommender.recommend(
            slot = slot(metric = MetricType.DISTANCE_M, repsMin = null, repsMax = null),
            block = block(),
            currentSessionSets = emptyList(),
            historySessions = listOf(
                listOf(
                    set("h1", 24.0, null, now - 2 * dayMs, metric = MetricType.DISTANCE_M),
                    set("h1", 24.0, null, now - 2 * dayMs + 1000, metric = MetricType.DISTANCE_M)
                )
            ),
            nowWallMs = now
        )
        assertEquals(RecommendationKind.MAINTAIN, carryWeighted.kind)
        assertEquals(24.0, carryWeighted.weightKg!!, 1e-6)
        assertNull(carryWeighted.suggestedUpKg)
    }

    @Test
    fun partitionBySessionSeparatesCurrentAndHistoryInOrder() {
        val desc = listOf(
            set("curr", 30.0, 10, now - 1_000L),
            set("curr", 28.0, 10, now - 2_000L),
            set("h1", 26.0, 12, now - 2 * dayMs + 2000),
            set("h1", 26.0, 11, now - 2 * dayMs + 1000),
            set("h2", 24.0, 12, now - 6 * dayMs)
        )
        val (current, history) = WeightRecommender.partitionBySession(desc, "curr")
        assertEquals(listOf(28.0, 30.0), current.map { it.actualWeightKg })
        assertEquals(2, history.size)
        assertEquals(listOf(11, 12), history[0].map { it.actualReps })
        assertEquals(listOf(24.0), history[1].map { it.actualWeightKg })
    }

    @Test
    fun easyRpeSingleSessionAllowsEarlyUpgrade() {
        val s1 = listOf(
            set("h1", 26.0, 12, now - 2 * dayMs).copy(rpe = 6),
            set("h1", 26.0, 12, now - 2 * dayMs + 1000).copy(rpe = 6),
            set("h1", 26.0, 12, now - 2 * dayMs + 2000).copy(rpe = 6)
        )
        val rec = WeightRecommender.recommend(
            slot = slot(),
            block = block(),
            currentSessionSets = emptyList(),
            historySessions = listOf(s1),
            nowWallMs = now
        )
        assertEquals(RecommendationKind.PROGRESS_UP, rec.kind)
        assertEquals(28.5, rec.suggestedUpKg!!, 1e-6)
        assertTrue(rec.reason!!.contains("轻松"))
    }

    @Test
    fun nearFailureRpeBlocksUpgradeEvenAfterTwoSolidSessions() {
        val s1 = listOf(
            set("h1", 26.0, 12, now - 2 * dayMs).copy(rpe = 10),
            set("h1", 26.0, 12, now - 2 * dayMs + 1000).copy(rpe = 10),
            set("h1", 26.0, 12, now - 2 * dayMs + 2000).copy(rpe = 10)
        )
        val s2 = listOf(
            set("h2", 26.0, 12, now - 6 * dayMs).copy(rpe = 10),
            set("h2", 26.0, 12, now - 6 * dayMs + 1000).copy(rpe = 10),
            set("h2", 26.0, 12, now - 6 * dayMs + 2000).copy(rpe = 10)
        )
        val rec = WeightRecommender.recommend(
            slot = slot(),
            block = block(),
            currentSessionSets = emptyList(),
            historySessions = listOf(s1, s2),
            nowWallMs = now
        )
        assertEquals(RecommendationKind.MAINTAIN, rec.kind)
        assertNull(rec.suggestedUpKg)
        assertTrue(rec.reason!!.contains("力竭"))
    }

    @Test
    fun twoFailedSessionsSuggestStepBackWithoutChangingDefaultWeight() {
        val s1 = listOf(
            set("h1", 26.0, 6, now - 2 * dayMs),
            set("h1", 26.0, 6, now - 2 * dayMs + 1000),
            set("h1", 26.0, 6, now - 2 * dayMs + 2000)
        )
        val s2 = listOf(
            set("h2", 26.0, 6, now - 6 * dayMs),
            set("h2", 26.0, 6, now - 6 * dayMs + 1000),
            set("h2", 26.0, 6, now - 6 * dayMs + 2000)
        )
        val rec = WeightRecommender.recommend(
            slot = slot(),
            block = block(),
            currentSessionSets = emptyList(),
            historySessions = listOf(s1, s2),
            nowWallMs = now
        )
        assertEquals(RecommendationKind.MAINTAIN, rec.kind)
        assertEquals(26.0, rec.weightKg!!, 1e-6)
        assertNull(rec.suggestedUpKg)
        assertTrue(rec.reason!!.contains("未打满"))
    }

    @Test
    fun supportsNegativeAssistedWeightsAndProgressionTowardZero() {
        val s1 = listOf(
            set("h1", -15.0, 12, now - 2 * dayMs),
            set("h1", -15.0, 12, now - 2 * dayMs + 1000),
            set("h1", -15.0, 12, now - 2 * dayMs + 2000)
        )
        val s2 = listOf(
            set("h2", -15.0, 12, now - 6 * dayMs),
            set("h2", -15.0, 12, now - 6 * dayMs + 1000),
            set("h2", -15.0, 12, now - 6 * dayMs + 2000)
        )
        val rec = WeightRecommender.recommend(
            slot = slot(targetWeightKg = -15.0, latestWeightKg = -15.0),
            block = block(),
            currentSessionSets = emptyList(),
            historySessions = listOf(s1, s2),
            nowWallMs = now
        )
        assertEquals(RecommendationKind.PROGRESS_UP, rec.kind)
        assertEquals(-15.0, rec.weightKg!!, 1e-6)
        assertEquals(-12.5, rec.suggestedUpKg!!, 1e-6)
        assertEquals(2.5, rec.stepKg!!, 1e-6)
    }
}
