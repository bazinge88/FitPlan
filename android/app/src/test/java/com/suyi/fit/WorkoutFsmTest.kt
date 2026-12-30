package com.suyi.fit

import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.PlanSlot
import com.suyi.fit.domain.RestKind
import com.suyi.fit.domain.SessionStatus
import com.suyi.fit.domain.fsm.ExecutionState
import com.suyi.fit.domain.fsm.FsmEvent
import com.suyi.fit.domain.fsm.RestState
import com.suyi.fit.domain.fsm.WorkoutFsm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutFsmTest {

    private fun slot(
        id: String,
        code: String,
        exerciseId: String,
        metric: MetricType = MetricType.WEIGHT_REPS,
        cluster: String? = null,
        intra: Int? = null,
        laterality: Laterality = Laterality.BILATERAL,
        targetWeight: Double? = 10.0
    ) = PlanSlot(
        id = id,
        code = code,
        exerciseId = exerciseId,
        name = exerciseId,
        metric = metric,
        laterality = laterality,
        unitSuffix = null,
        targetWeightKg = targetWeight,
        latestWeightKg = targetWeight,
        repsMin = 8,
        repsMax = 8,
        clusterPattern = cluster,
        intraRestSec = intra,
        durationMin = null,
        durationMax = null,
        distanceMeters = null,
        cueText = null,
        finalCueText = null
    )

    private fun trisetDay() = listOf(
        PlanBlock(
            id = "block_a",
            type = BlockType.TRISET,
            roundsMin = 3,
            roundsMax = 4,
            restAfterRoundSec = 90,
            slots = listOf(
                slot("s1", "A1", "ex_a1", laterality = Laterality.UNILATERAL),
                slot("s2", "A2", "ex_a2"),
                slot("s3", "A3", "ex_a3", laterality = Laterality.UNILATERAL)
            )
        ),
        PlanBlock(
            id = "block_b",
            type = BlockType.SUPERSET,
            roundsMin = 3,
            roundsMax = 3,
            restAfterRoundSec = 90,
            slots = listOf(
                slot("s4", "B1", "ex_b1"),
                slot("s5", "B2", "ex_b2", metric = MetricType.ISOMETRIC_SEC, targetWeight = null)
            )
        )
    )

    private fun clusterDay() = listOf(
        PlanBlock(
            id = "block_1",
            type = BlockType.STRAIGHT,
            roundsMin = 3,
            roundsMax = 3,
            restAfterRoundSec = 90,
            slots = listOf(
                slot("c1", "1", "ex_clean", cluster = "3+3", intra = 15, laterality = Laterality.UNILATERAL)
            )
        )
    )

    private fun initialState(blocks: List<PlanBlock>) = ExecutionState(
        sessionId = "session-1",
        dayId = "v2_day_1",
        dayTitle = "上肢 A",
        startedAt = 1_000L,
        status = SessionStatus.ACTIVE,
        blocks = blocks
    )

    private fun complete(state: ExecutionState, weight: Double? = 10.0, reps: Int? = 8, elapsed: Long = 10_000L) =
        WorkoutFsm.apply(
            state,
            WorkoutFsm.Action.CompleteSet(
                weightKg = weight,
                reps = reps,
                durationSec = null,
                distanceMeters = null,
                elapsedNow = elapsed,
                wallNow = elapsed
            )
        )

    @Test
    fun trisetRotatesSlotsAndRestsOnlyAtRoundEnd() {
        var state = initialState(trisetDay())

        var transition = complete(state)
        state = transition.state
        assertEquals(1, state.slotIndex)
        assertNull(state.rest) // 组内轮转不休息
        assertEquals("A1", transition.draft?.exerciseId?.let { "A1" })

        transition = complete(state)
        state = transition.state
        assertEquals(2, state.slotIndex)
        assertNull(state.rest)

        transition = complete(state)
        state = transition.state
        assertEquals(1, state.roundIndex)
        assertEquals(0, state.slotIndex)
        assertNotNull(state.rest)
        assertEquals(RestKind.ROUND_REST, state.rest?.kind)
        assertEquals(90, state.rest?.durationSec)
        assertEquals(3, state.progress["block_a"]?.setsLogged)
    }

    @Test
    fun clusterSplitsIntoMicroStagesThenLogsWholeSet() {
        var state = initialState(clusterDay())

        var transition = complete(state, weight = 10.0, reps = 3)
        state = transition.state
        assertNull(transition.draft) // 第一段不落盘
        assertEquals(1, state.clusterStage)
        assertEquals(RestKind.INTRA_SET, state.rest?.kind)
        assertEquals(15, state.rest?.durationSec)
        assertEquals(listOf(3), state.clusterReps)

        transition = complete(state, weight = 10.0, reps = 3)
        state = transition.state
        val draft = transition.draft
        assertNotNull(draft)
        assertEquals(6, draft?.reps)               // 3+3 合并为 6
        assertEquals("3+3", draft?.clusterSplitsDone)
        assertTrue(draft?.isClusterSet == true)
        assertEquals(0, state.clusterStage)
        assertEquals(1, state.roundIndex)
        assertEquals(RestKind.ROUND_REST, state.rest?.kind)
    }

    @Test
    fun fourthRoundIsOptionalThenAdvancesToNextBlock() {
        var state = initialState(trisetDay())
        // 完整跑 3 轮（每轮 A1 A2 A3）
        repeat(9) { state = complete(state, elapsed = 10_000L + it * 1_000L).state }
        assertTrue(state.pendingOptionalRound)
        assertEquals(0, state.blockIndex)
        assertEquals(3, state.roundIndex)

        // 选择"再加一轮"
        state = WorkoutFsm.apply(state, WorkoutFsm.Action.AddExtraRound).state
        assertFalse(state.pendingOptionalRound)
        assertEquals(3, state.roundIndex)

        repeat(3) { state = complete(state, elapsed = 60_000L + it * 1_000L).state }
        assertEquals(1, state.blockIndex)
        assertEquals("block_b", state.currentBlock?.id)
        assertEquals(0, state.roundIndex)
        assertTrue(state.progress["block_a"]?.done == true)
    }

    @Test
    fun jumpingBlocksKeepsProgressAndRestoresRound() {
        var state = initialState(trisetDay())
        repeat(4) { state = complete(state, elapsed = 10_000L + it * 1_000L).state } // A 组第 2 轮 A1
        assertEquals(1, state.roundIndex)

        state = WorkoutFsm.apply(state, WorkoutFsm.Action.JumpToBlock("block_b")).state
        assertEquals("block_b", state.currentBlock?.id)
        assertEquals(0, state.roundIndex)
        assertNull(state.rest)

        state = WorkoutFsm.apply(state, WorkoutFsm.Action.JumpToBlock("block_a")).state
        assertEquals("block_a", state.currentBlock?.id)
        assertEquals(1, state.roundIndex) // 原块已完成轮数被保留
        assertEquals(4, state.progress["block_a"]?.setsLogged)
    }

    @Test
    fun pauseAndResumeAreIdempotent() {
        var state = initialState(trisetDay())
        state = WorkoutFsm.apply(state, WorkoutFsm.Action.Pause(1_000L)).state
        assertEquals(SessionStatus.PAUSED, state.status)
        val pausedAgain = WorkoutFsm.apply(state, WorkoutFsm.Action.Pause(2_000L)).state
        assertEquals(state, pausedAgain) // 幂等

        state = WorkoutFsm.apply(state, WorkoutFsm.Action.Resume(3_000L)).state
        assertEquals(SessionStatus.ACTIVE, state.status)
        val resumedAgain = WorkoutFsm.apply(state, WorkoutFsm.Action.Resume(4_000L)).state
        assertEquals(state, resumedAgain)

        // 暂停态不接受打卡
        val blocked = complete(state.copy(status = SessionStatus.PAUSED))
        assertEquals(0, blocked.state.progress.size)
    }

    @Test
    fun restCountdownIgnoresDelayDriftAndSurvivesReboot() {
        val rest = RestState(
            kind = RestKind.ROUND_REST,
            durationSec = 90,
            targetElapsedMs = 1_000L + 90_000L,
            wallDeadlineMs = 1_700_000_000_000L + 90_000L
        )
        // 息屏 60 秒：剩余时间由目标时间戳派生，不累积误差
        assertEquals(30_000L, rest.remainingMs(61_000L, 1_700_000_061_000L))
        assertEquals(0L, rest.remainingMs(200_000L, 1_700_000_200_000L))

        // 设备重启：elapsedRealtime 归零 → 自动回落到墙钟
        assertEquals(29_000L, rest.remainingMs(0L, 1_700_000_061_000L))

        // +15s 不改变墙钟语义
        val extended = rest.extend(15, 1_000L, 1_700_000_000_000L)
        assertEquals(105, extended.durationSec)
        assertEquals(105_000L, extended.remainingMs(1_000L, 1_700_000_000_000L))

        // 重启后（elapsedNow 归零）点 +15s：targetElapsedMs 必须留在单调时钟域，绝不能写入墙钟值
        val postReboot = rest.extend(15, 0L, 1_700_000_061_000L)
        assertEquals(44_000L, postReboot.targetElapsedMs)
        assertEquals(44_000L, postReboot.remainingMs(0L, 1_700_000_061_000L))
        assertEquals(34_000L, postReboot.remainingMs(10_000L, 1_700_000_071_000L))
    }

    @Test
    fun nonLinearJumpCompletingLastBlockLoopsBackToUnfinishedBlock() {
        var state = initialState(trisetDay())
        // 跳过 A 组先练最后一块 B 组（3 轮 × 2 槽 = 6 组）
        state = WorkoutFsm.apply(state, WorkoutFsm.Action.JumpToBlock("block_b")).state
        assertEquals("block_b", state.currentBlock?.id)

        repeat(6) {
            state = complete(state, elapsed = 10_000L + it * 1_000L).state
        }
        // B 组练完，但 A 组未完成 → 决不能提前结束会话，应自动回到 A 组
        assertEquals(SessionStatus.ACTIVE, state.status)
        assertEquals("block_a", state.currentBlock?.id)
        assertTrue(state.progress["block_b"]?.done == true)
        assertFalse(state.progress["block_a"]?.done == true)

        // 练完 A 组 3 轮后选择结束本块 → 此时全部块完成，会话才真正 COMPLETED
        repeat(9) { state = complete(state, elapsed = 30_000L + it * 1_000L).state }
        assertTrue(state.pendingOptionalRound)
        val finished = WorkoutFsm.apply(state, WorkoutFsm.Action.FinishBlockNow(50_000L, 50_000L))
        assertEquals(SessionStatus.COMPLETED, finished.state.status)
        assertEquals(FsmEvent.SessionFinished, finished.event)
    }

    @Test
    fun jumpingMidTrisetPreservesSlotIndexOnReturn() {
        var state = initialState(trisetDay())
        // A 组第 1 轮做完 A1、A2，停在 A3（slotIndex = 2）
        repeat(2) { state = complete(state, elapsed = 10_000L + it * 1_000L).state }
        assertEquals(2, state.slotIndex)

        state = WorkoutFsm.apply(state, WorkoutFsm.Action.JumpToBlock("block_b")).state
        assertEquals(0, state.slotIndex)

        state = WorkoutFsm.apply(state, WorkoutFsm.Action.JumpToBlock("block_a")).state
        assertEquals(0, state.roundIndex)
        assertEquals(2, state.slotIndex) // 回到精确槽位 A3
    }

    @Test
    fun optionalRoundStartsRestImmediatelyAndKeepsRestOnAddExtraRound() {
        var state = initialState(trisetDay())
        var lastEvent: FsmEvent? = null
        repeat(9) {
            val t = complete(state, elapsed = 10_000L + it * 1_000L)
            state = t.state
            lastEvent = t.event
        }
        assertTrue(state.pendingOptionalRound)
        assertNotNull(state.rest)
        assertEquals(RestKind.ROUND_REST, state.rest?.kind)
        assertEquals(FsmEvent.RestStarted, lastEvent)

        val added = WorkoutFsm.apply(state, WorkoutFsm.Action.AddExtraRound).state
        assertFalse(added.pendingOptionalRound)
        assertNotNull(added.rest)
    }

    @Test
    fun warmupSetDoesNotAdvanceCursorOrProgress() {
        val state = initialState(trisetDay())
        val transition = WorkoutFsm.apply(
            state,
            WorkoutFsm.Action.CompleteSet(
                weightKg = 5.0,
                reps = 12,
                durationSec = null,
                distanceMeters = null,
                elapsedNow = 10_000L,
                wallNow = 10_000L,
                isWarmup = true
            )
        )
        assertNotNull(transition.draft)
        assertTrue(transition.draft!!.isWarmup)
        assertEquals(state, transition.state) // 游标、进度、休息全不动
    }

    @Test
    fun asymmetricClusterRecordsActualCompletedSplits() {
        val asymBlock = listOf(
            PlanBlock(
                id = "b_asym",
                type = BlockType.STRAIGHT,
                roundsMin = 2,
                roundsMax = 2,
                restAfterRoundSec = 90,
                slots = listOf(slot("c1", "1", "ex_c", cluster = "5+3", intra = 15))
            )
        )
        var state = initialState(asymBlock)
        state = complete(state, reps = 5, elapsed = 10_000L).state
        val second = complete(state, reps = 2, elapsed = 25_000L)
        assertEquals(7, second.draft?.reps)
        assertEquals("5+2", second.draft?.clusterSplitsDone)
    }

    @Test
    fun skipCurrentSetNeverProducesDraftAndCountsSkipped() {
        var state = initialState(trisetDay())
        // 跳过 A1 → 进到 A2，不产生 draft，setsLogged = 0，setsSkipped = 1，无强制休息
        val t1 = WorkoutFsm.apply(state, WorkoutFsm.Action.SkipCurrentSet(10_000L, 10_000L))
        assertNull(t1.draft)
        assertNull(t1.state.rest)
        assertEquals(1, t1.state.slotIndex)
        assertEquals(0, t1.state.totalSetsLogged)
        assertEquals(1, t1.state.totalSetsSkipped)

        // 群聚组在第一段后跳过整组：清零群聚微阶段并进入下一轮
        var clusterState = initialState(clusterDay())
        clusterState = complete(clusterState, reps = 3, elapsed = 10_000L).state
        assertEquals(1, clusterState.clusterStage)
        val skippedCluster = WorkoutFsm.apply(clusterState, WorkoutFsm.Action.SkipCurrentSet(12_000L, 12_000L))
        assertNull(skippedCluster.draft)
        assertEquals(0, skippedCluster.state.clusterStage)
        assertTrue(skippedCluster.state.clusterReps.isEmpty())
        assertEquals(1, skippedCluster.state.roundIndex)
        assertEquals(0, skippedCluster.state.totalSetsLogged)
        assertEquals(1, skippedCluster.state.totalSetsSkipped)
    }

    @Test
    fun finishBlockEarlyWorksAnytimeAndSkipsRemainingRounds() {
        var state = initialState(trisetDay())
        state = complete(state, elapsed = 10_000L).state
        val finished = WorkoutFsm.apply(state, WorkoutFsm.Action.FinishBlockNow(20_000L, 20_000L))
        assertNull(finished.draft)
        assertTrue(finished.state.progress["block_a"]?.done == true)
        assertEquals(1, finished.state.totalSetsLogged)
        assertEquals("block_b", finished.state.currentBlock?.id)
    }

    @Test
    fun skipBlockCanBeResumedLaterOrBypassedAtEnd() {
        var state = initialState(trisetDay())
        // 在 A 组做完 A1 后，跳过整个 A 组
        state = complete(state, elapsed = 10_000L).state
        state = WorkoutFsm.apply(state, WorkoutFsm.Action.SkipBlock("block_a", 15_000L)).state
        assertEquals("block_b", state.currentBlock?.id)
        assertTrue(state.progress["block_a"]?.skipped == true)
        assertEquals(1, state.skippedBlockCount)

        // 做完 B 组全部 6 组 → 不直接结束，而是提示还有已跳过动作
        repeat(6) { state = complete(state, elapsed = 20_000L + it * 1_000L).state }
        assertEquals(SessionStatus.ACTIVE, state.status)
        assertTrue(state.awaitingSkippedDecision)

        // 选择继续已跳过动作 → 精确回到 A 组第 1 轮第 2 槽 A2
        state = WorkoutFsm.apply(state, WorkoutFsm.Action.ResumeFirstSkippedBlock).state
        assertFalse(state.awaitingSkippedDecision)
        assertEquals("block_a", state.currentBlock?.id)
        assertEquals(0, state.roundIndex)
        assertEquals(1, state.slotIndex)
        assertFalse(state.progress["block_a"]?.skipped == true)
    }

    @Test
    fun dynamicRoundsAndReorderingHaveNoFixedEightRoundCap() {
        var state = initialState(trisetDay())
        // 自由设置到 12 组（突破旧的 8 轮限制）
        state = WorkoutFsm.apply(state, WorkoutFsm.Action.SetTargetRounds("block_a", 12, 10_000L)).state
        assertEquals(12, state.blocks[0].roundsMin)
        assertEquals(12, state.blocks[0].roundsMax)
        // 临时再加 2 组 → 14 组
        state = WorkoutFsm.apply(state, WorkoutFsm.Action.AddTargetRounds("block_a", 2)).state
        assertEquals(14, state.blocks[0].roundsMax)

        // 调整顺序把 block_b 移到第一位，当前游标仍停在 block_a
        state = WorkoutFsm.apply(state, WorkoutFsm.Action.MoveBlock("block_b", -1)).state
        assertEquals(listOf("block_b", "block_a"), state.blocks.map { it.id })
        assertEquals("block_a", state.currentBlock?.id)
        assertEquals(1, state.blockIndex)
    }
}
