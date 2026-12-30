package com.suyi.fit

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.suyi.fit.data.FitDatabase
import com.suyi.fit.data.PlanRepository
import com.suyi.fit.data.SessionRepository
import com.suyi.fit.data.seed.V2DatabaseSeeder
import com.suyi.fit.domain.SessionStatus
import com.suyi.fit.domain.fsm.WorkoutFsm
import com.suyi.fit.platform.FakeMonotonicClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SessionExecutionTest {

    private lateinit var database: FitDatabase
    private lateinit var repository: SessionRepository
    private lateinit var clock: FakeMonotonicClock
    private lateinit var context: Context

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, FitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        V2DatabaseSeeder(database).seedIfNeeded()
        clock = FakeMonotonicClock()
        repository = SessionRepository(
            dao = database.sessionExecutionDao(),
            planRepository = PlanRepository(database.workoutPlanDao()),
            clock = clock
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun completingSetsPersistsCursorAndRemembersWeight() = runTest {
        val state = repository.newSession("v2_day_1")
        assertNotNull(state)

        // 首个动作（跪姿肩环绕）默认 0kg，首次改为 20kg 应回写到主档
        val transition = repository.handle(
            state!!,
            WorkoutFsm.Action.CompleteSet(
                weightKg = 20.0,
                reps = 10,
                durationSec = null,
                distanceMeters = null,
                elapsedNow = clock.elapsedRealtimeMs(),
                wallNow = clock.wallClockMs()
            )
        )
        assertEquals(1, transition.state.roundIndex)
        assertEquals(0, transition.state.slotIndex)

        val saved = database.workoutPlanDao().exercise("ex_kneeling_shoulder_circle")
        assertEquals(20.0, saved?.latestWeightKg!!, 1e-6)

        val session = repository.session(state.sessionId)
        assertEquals(1, session?.activeRoundIndex)
        assertEquals(0, session?.activeSlotIndex)
        assertEquals(1, database.sessionExecutionDao().totalSetCount())
    }

    @Test
    fun coldStartRestoresCursorAndRestTarget() = runTest {
        var state = repository.newSession("v2_day_2")!!
        // 跳到群聚动作块 v2_day_2_block_2（3+3 杠铃片爆发翻举）：完成第一段 → 进入 15s 微间歇
        state = repository.handle(state, WorkoutFsm.Action.JumpToBlock("v2_day_2_block_2")).state
        state = repository.handle(
            state,
            WorkoutFsm.Action.CompleteSet(10.0, 3, null, null, clock.elapsedRealtimeMs(), clock.wallClockMs())
        ).state
        assertEquals(1, state.clusterStage)
        assertNotNull(state.rest)

        // 模拟进程被杀：内存状态全丢，只靠 Room 里的游标与时间戳重建
        val restored = repository.restore()
        assertNotNull(restored)
        assertEquals("v2_day_2", restored!!.dayId)
        assertEquals(state.clusterStage, restored.clusterStage)
        assertNotNull(restored.rest)
        assertEquals(state.rest!!.targetElapsedMs, restored.rest!!.targetElapsedMs)
        // 微间歇没有落盘任何"整组"，只有第一段
        assertEquals(0, repository.setsForSession(state.sessionId).size)

        // 息屏 20 秒后恢复：剩余时间由单调目标时间戳派生
        clock.advance(20_000L)
        val remaining = restored.rest!!.remainingMs(clock.elapsedRealtimeMs(), clock.wallClockMs())
        assertEquals(0L, remaining)
    }

    @Test
    fun crossDaySwitchKeepsSingleOpenSession() = runTest {
        val day1 = repository.newSession("v2_day_1")!!

        clock.advance(5_000L)
        val day2 = repository.switchDay(day1, "v2_day_2", suspendCurrent = true)!!
        assertEquals("v2_day_2", day2.dayId)

        val paused = repository.session(day1.sessionId)
        assertEquals(SessionStatus.PAUSED, paused?.status)

        val open = repository.resumable()
        assertEquals(day2.sessionId, open?.id)

        // 切回 Day 1：挂起 Day 2，恢复 Day 1 游标
        clock.advance(5_000L)
        val backToDay1 = repository.switchDay(day2, "v2_day_1", suspendCurrent = true)!!
        assertEquals("v2_day_1", backToDay1.dayId)
        val restored = repository.restore()
        assertEquals("v2_day_1", restored?.dayId)

        // 幂等：重复切换到当前日不产生幽灵会话
        val same = repository.switchDay(restored, "v2_day_1", suspendCurrent = true)
        assertEquals(restored?.sessionId, same?.sessionId)

        // 不变量：任何时刻至多一个 ACTIVE；挂起会话可以并存（这正是"随时切回"的前提）
        val activeSessions = database.sessionExecutionDao().allSessions()
            .filter { it.status == SessionStatus.ACTIVE }
        assertEquals(1, activeSessions.size)
    }

    @Test
    fun finishingLastBlockClosesSessionAndShowsInHistory() = runTest {
        var state = repository.newSession("v2_day_2")!!
        // 群聚组需要两段点击，因此动作次数 > 组数；跑到状态机关闭为止
        var actions = 0
        while (state.status == SessionStatus.ACTIVE && actions < 60) {
            clock.advance(1_000L)
            state = repository.handle(
                state,
                WorkoutFsm.Action.CompleteSet(
                    weightKg = 20.0,
                    reps = 8,
                    durationSec = null,
                    distanceMeters = null,
                    elapsedNow = clock.elapsedRealtimeMs(),
                    wallNow = clock.wallClockMs()
                )
            ).state
            actions++
        }
        val totalSets = repository.setsForSession(state.sessionId).size
        assertEquals(SessionStatus.COMPLETED, state.status)
        assertFalse(state.rest != null)

        val timeline = database.telemetryAndHistoryDao().timeline(10)
        assertEquals(1, timeline.size)
        assertEquals(totalSets, timeline.first().setCount)
        assertEquals(state.setsPlanned, totalSets)
        assertNotNull(timeline.first().finishedAt)
    }

    @Test
    fun coldStartRestoresPendingOptionalRoundAndNonLinearDoneFlags() = runTest {
        // 构造一个带弹性轮次（3-4 轮 × 2 槽）的测试块以验证冷启动恢复
        database.workoutPlanDao().updateBlockRounds("v2_day_1_block_a", 3, 4)
        var state = repository.newSession("v2_day_1")!!
        // 先跳到 block_b（3 轮 × 3 槽）做完 9 组标记完成，再跳回 block_a 做完 3 轮（6 组）进入 pendingOptionalRound
        state = repository.handle(state, WorkoutFsm.Action.JumpToBlock("v2_day_1_block_b")).state
        repeat(9) {
            clock.advance(1_000L)
            state = repository.handle(
                state,
                WorkoutFsm.Action.CompleteSet(10.0, 8, null, null, clock.elapsedRealtimeMs(), clock.wallClockMs())
            ).state
        }
        // block_b 完成，应自动切到未完成的 block_1
        assertEquals("v2_day_1_block_1", state.currentBlock?.id)
        assertTrue(state.progress["v2_day_1_block_b"]?.done == true)

        state = repository.handle(state, WorkoutFsm.Action.JumpToBlock("v2_day_1_block_a")).state
        // 完成 block_a 3 轮（6 组）进入弹性加轮选择态
        repeat(6) {
            clock.advance(1_000L)
            state = repository.handle(
                state,
                WorkoutFsm.Action.CompleteSet(15.0, 8, null, null, clock.elapsedRealtimeMs(), clock.wallClockMs())
            ).state
        }
        assertTrue(state.pendingOptionalRound)

        // 模拟进程被杀重启恢复
        val restored = repository.restore()!!
        assertTrue(restored.pendingOptionalRound)
        assertEquals("v2_day_1_block_a", restored.currentBlock?.id)
        assertTrue(restored.progress["v2_day_1_block_b"]?.done == true)
        assertFalse(restored.progress["v2_day_1_block_a"]?.done == true)
    }

    @Test
    fun historyFlowReflectsCompletedSessionImmediately() = runTest {
        assertTrue(database.telemetryAndHistoryDao().observeTimeline(10).first().isEmpty())

        var state = repository.newSession("v2_day_2")!!
        state = repository.handle(
            state,
            WorkoutFsm.Action.CompleteSet(20.0, 8, null, null, clock.elapsedRealtimeMs(), clock.wallClockMs(), isWarmup = true)
        ).state
        state = repository.handle(
            state,
            WorkoutFsm.Action.Abort(clock.wallClockMs())
        ).state

        val emitted = database.telemetryAndHistoryDao().observeTimeline(10).first()
        assertEquals(1, emitted.size)
        // 热身组不计入工作容量与正式组数
        assertEquals(0, emitted.first().setCount)
        assertEquals(0.0, emitted.first().volumeKg, 1e-6)
    }

    @Test
    fun undoLastSetAtomicallyRewindsCursorDeletesSetAndRestoresWeight() = runTest {
        val state = repository.newSession("v2_day_1")!!
        val originalWeight = database.workoutPlanDao().exercise("ex_kneeling_shoulder_circle")?.latestWeightKg

        val result = repository.handleWithReceipt(
            state,
            WorkoutFsm.Action.CompleteSet(25.0, 10, null, null, clock.elapsedRealtimeMs(), clock.wallClockMs())
        )
        assertNotNull(result.receipt)
        assertEquals(1, result.transition.state.roundIndex)
        assertEquals(0, result.transition.state.slotIndex)
        assertEquals(1, database.sessionExecutionDao().totalSetCount())
        assertEquals(25.0, database.workoutPlanDao().exercise("ex_kneeling_shoulder_circle")?.latestWeightKg!!, 1e-6)

        val rewound = repository.undoLastSet(result.receipt!!)
        assertEquals(0, rewound.roundIndex)
        assertEquals(0, rewound.slotIndex)
        assertEquals(0, database.sessionExecutionDao().totalSetCount())
        assertEquals(originalWeight, database.workoutPlanDao().exercise("ex_kneeling_shoulder_circle")?.latestWeightKg)
        assertEquals(0, repository.session(state.sessionId)?.activeRoundIndex)
        assertEquals(0, repository.session(state.sessionId)?.activeSlotIndex)
    }

    @Test
    fun warmupSetDoesNotOverwriteLatestWeight() = runTest {
        val state = repository.newSession("v2_day_1")!!
        val before = database.workoutPlanDao().exercise("ex_kneeling_shoulder_circle")?.latestWeightKg

        val result = repository.handleWithReceipt(
            state,
            WorkoutFsm.Action.CompleteSet(
                weightKg = 5.0,
                reps = 15,
                durationSec = null,
                distanceMeters = null,
                elapsedNow = clock.elapsedRealtimeMs(),
                wallNow = clock.wallClockMs(),
                isWarmup = true
            )
        )
        assertNotNull(result.receipt)
        assertEquals(0, result.transition.state.slotIndex)
        assertEquals(before, database.workoutPlanDao().exercise("ex_kneeling_shoulder_circle")?.latestWeightKg)
        assertEquals(1, database.sessionExecutionDao().totalSetCount())
        assertTrue(repository.setsForSession(state.sessionId).first().isWarmup)
    }

    @Test
    fun prSummaryExcludingSessionDetectsNewSessionPrAccurately() = runTest {
        // 第 1 次训练：20kg × 8
        var s1 = repository.newSession("v2_day_1")!!
        s1 = repository.handle(
            s1,
            WorkoutFsm.Action.CompleteSet(20.0, 8, null, null, clock.elapsedRealtimeMs(), clock.wallClockMs())
        ).state
        repository.handle(s1, WorkoutFsm.Action.FinishEarly(clock.wallClockMs()))

        // 第 2 次训练：25kg × 8
        clock.advance(86_400_000L)
        var s2 = repository.newSession("v2_day_1")!!
        s2 = repository.handle(
            s2,
            WorkoutFsm.Action.CompleteSet(25.0, 8, null, null, clock.elapsedRealtimeMs(), clock.wallClockMs())
        ).state
        repository.handle(s2, WorkoutFsm.Action.FinishEarly(clock.wallClockMs()))

        val priorPr = database.telemetryAndHistoryDao()
            .prSummaryExcludingSession("ex_kneeling_shoulder_circle", s2.sessionId)
        assertEquals(20.0, priorPr.maxWeightKg!!, 1e-6)
        assertEquals(1, priorPr.totalSets)
    }

    @Test
    fun sessionFreedomAdjustmentsSurviveColdStartWithoutMutatingTemplate() = runTest {
        var state = repository.newSession("v2_day_1")!!
        val originalDay = PlanRepository(database.workoutPlanDao()).day("v2_day_1")!!
        val origFirstRounds = originalDay.blocks.first().roundsMax
        val origOrder = originalDay.blocks.map { it.id }

        // 跳过第 1 组、把第 1 块改到 10 组、跳过整块到第 2 块并上移第 2 块
        state = repository.handle(state, WorkoutFsm.Action.SkipCurrentSet(1_000L, 1_000L)).state
        state = repository.handle(state, WorkoutFsm.Action.SetTargetRounds(origOrder[0], 10, 2_000L)).state
        state = repository.handle(state, WorkoutFsm.Action.SkipBlock(origOrder[0], 3_000L)).state
        state = repository.handle(state, WorkoutFsm.Action.MoveBlock(origOrder[1], -1)).state

        // 跳过组绝对不能写进 logged_sets
        assertEquals(0, repository.setsForSession(state.sessionId).size)

        // 模拟进程被杀冷启动恢复
        val restored = repository.restore()!!
        assertEquals(origOrder[1], restored.blocks.first().id)
        assertEquals(10, restored.blocks.first { it.id == origOrder[0] }.roundsMax)
        assertTrue(restored.progress[origOrder[0]]?.skipped == true)
        assertEquals(1, restored.progress[origOrder[0]]?.setsSkipped)

        // 原始模板完全未被污染
        val templateAfter = PlanRepository(database.workoutPlanDao()).day("v2_day_1")!!
        assertEquals(origOrder, templateAfter.blocks.map { it.id })
        assertEquals(origFirstRounds, templateAfter.blocks.first().roundsMax)

        // 若用户显式调用 restoreSnapshot 撤销，回到之前状态
        val rolledBack = repository.restoreSnapshot(state.copy(blocks = originalDay.blocks))
        assertEquals(origOrder, rolledBack.blocks.map { it.id })
    }
}
