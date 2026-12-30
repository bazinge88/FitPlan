package com.suyi.fit

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.suyi.fit.data.FitDatabase
import com.suyi.fit.data.backup.BackupService
import com.suyi.fit.data.entity.BlockExerciseEntity
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.data.entity.WorkoutBlockEntity
import com.suyi.fit.data.entity.WorkoutDayEntity
import com.suyi.fit.data.entity.WorkoutSessionEntity
import com.suyi.fit.data.seed.SeedPlan
import com.suyi.fit.data.seed.V2DatabaseSeeder
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.SessionStatus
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
class NegativeWeightAndTemplateMigrationTest {

    private lateinit var context: Context
    private lateinit var database: FitDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, FitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun invariantsSupportNegativeZeroAndNullDistinctly() {
        assertNull(Invariants.clampWeightKg(null))
        assertNull(Invariants.clampWeightKg(Double.NaN))
        assertEquals(0.0, Invariants.clampWeightKg(0.0)!!, 1e-9)
        assertEquals(-15.0, Invariants.clampWeightKg(-15.0)!!, 1e-9)
        assertEquals(-1000.0, Invariants.clampWeightKg(-2500.0)!!, 1e-9)
        assertEquals(1000.0, Invariants.clampWeightKg(2500.0)!!, 1e-9)

        assertEquals("待填", Invariants.formatWeight(null))
        assertEquals("0", Invariants.formatWeight(0.0))
        assertEquals("-15", Invariants.formatWeight(-15.0))
        assertEquals("-12.5", Invariants.formatWeight(-12.5))

        assertEquals("-", Invariants.toggleWeightSign(""))
        assertEquals("", Invariants.toggleWeightSign("-"))
        assertEquals("-", Invariants.toggleWeightSign("0"))
        assertEquals("-15", Invariants.toggleWeightSign("15"))
        assertEquals("15", Invariants.toggleWeightSign("-15"))
        assertEquals("-12.5", Invariants.sanitizeSignedDecimal("-12.5abc"))
        assertEquals("-12.59", Invariants.sanitizeSignedDecimal("-12.5.9"))
        assertEquals("125", Invariants.sanitizeSignedDecimal("12-5"))

        assertNull(Invariants.epleyOneRepMax(-15.0, 8))
        assertNull(Invariants.epleyOneRepMax(0.0, 8))
        assertNull(Invariants.epleyOneRepMax(null, 8))
    }

    @Test
    fun backupRoundTripAndVolumeClampWorkForNegativeWeights() = runTest {
        V2DatabaseSeeder(database).seedIfNeeded()
        val planDao = database.workoutPlanDao()
        val sessionDao = database.sessionExecutionDao()
        val now = 1_765_700_000_000L

        planDao.insertExercise(
            ExerciseMasterEntity(
                id = "ex_assisted_pullup",
                name = "助力引体向上",
                primaryMetric = MetricType.WEIGHT_REPS,
                laterality = Laterality.BILATERAL,
                latestWeightKg = -15.0,
                muscleGroup = "BACK"
            )
        )
        planDao.insertSlots(
            listOf(
                BlockExerciseEntity(
                    id = "v2_day_1_block_b_assisted",
                    blockId = "v2_day_1_block_b",
                    exerciseId = "ex_assisted_pullup",
                    code = "B4",
                    targetWeightKg = -17.5,
                    targetRepsMin = 8,
                    targetRepsMax = 8,
                    sortOrder = 4
                )
            )
        )
        sessionDao.insertSessionIgnore(
            WorkoutSessionEntity(
                id = "sess-neg",
                dayIdSnapshot = "v2_day_1",
                dayTitleSnapshot = "上肢 A",
                status = SessionStatus.COMPLETED,
                startedAt = now,
                lastActiveAt = now + 1000,
                finishedAt = now + 60_000
            )
        )
        sessionDao.insertSetIgnore(
            LoggedSetEntity(
                id = "set-neg",
                sessionId = "sess-neg",
                exerciseId = "ex_assisted_pullup",
                exerciseNameSnapshot = "助力引体向上",
                blockIdSnapshot = "v2_day_1_block_b",
                blockLabelSnapshot = "B组",
                blockTypeSnapshot = BlockType.TRISET,
                primaryMetricSnapshot = MetricType.WEIGHT_REPS,
                lateralitySnapshot = Laterality.BILATERAL,
                roundIndex = 1,
                isClusterSet = false,
                actualWeightKg = -15.0,
                actualReps = 10,
                completedAt = now + 1000
            )
        )
        sessionDao.insertSetIgnore(
            LoggedSetEntity(
                id = "set-zero",
                sessionId = "sess-neg",
                exerciseId = "ex_assisted_pullup",
                exerciseNameSnapshot = "助力引体向上",
                blockIdSnapshot = "v2_day_1_block_b",
                blockLabelSnapshot = "B组",
                blockTypeSnapshot = BlockType.TRISET,
                primaryMetricSnapshot = MetricType.WEIGHT_REPS,
                lateralitySnapshot = Laterality.BILATERAL,
                roundIndex = 2,
                isClusterSet = false,
                actualWeightKg = 0.0,
                actualReps = 6,
                completedAt = now + 2000
            )
        )
        sessionDao.insertSetIgnore(
            LoggedSetEntity(
                id = "set-pos",
                sessionId = "sess-neg",
                exerciseId = "ex_flat_bb_bench_press",
                exerciseNameSnapshot = "平板杠铃卧推",
                blockIdSnapshot = "v2_day_1_block_a",
                blockLabelSnapshot = "A组",
                blockTypeSnapshot = BlockType.SUPERSET,
                primaryMetricSnapshot = MetricType.WEIGHT_REPS,
                lateralitySnapshot = Laterality.BILATERAL,
                roundIndex = 1,
                isClusterSet = false,
                actualWeightKg = 30.0,
                actualReps = 8,
                completedAt = now + 3000
            )
        )

        // 负重量不抵扣正容量：30 * 8 = 240；负重量组本身单动作容量为 0，topWeightKg = 0.0（-15 与 0 的最大值）
        val telemetry = database.telemetryAndHistoryDao().telemetry("ex_assisted_pullup", 0L).single()
        assertEquals(0.0, telemetry.topWeightKg!!, 1e-6)
        assertEquals(0.0, telemetry.sessionVolumeKg, 1e-6)
        assertTrue(telemetry.setsBrief.contains("-15kg×10"))
        assertTrue(telemetry.setsBrief.contains("0kg×6"))
        assertEquals(240.0, database.telemetryAndHistoryDao().weeklyVolume(0L).single().volumeKg, 1e-6)
        assertEquals(240.0, database.telemetryAndHistoryDao().timeline(10).single().volumeKg, 1e-6)

        val service = BackupService(context, database)
        val md = service.exportMarkdown()
        assertTrue(md.contains("-15kg × 10"))
        assertTrue(md.contains("总容量：240 kg"))

        val json = service.exportJson()
        assertTrue(json.contains("\"targetWeightKg\":-17.5"))
        assertTrue(json.contains("\"latestWeightKg\":-15"))
        assertTrue(json.contains("\"actualWeightKg\":-15"))

        val restoredDb = Room.inMemoryDatabaseBuilder(context, FitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val report = BackupService(context, restoredDb).importJson(json, overwriteTemplates = true)
            assertTrue(report.error, report.success)
            assertEquals(-15.0, restoredDb.workoutPlanDao().exercise("ex_assisted_pullup")!!.latestWeightKg!!, 1e-6)
            assertEquals(-17.5, restoredDb.workoutPlanDao().slot("v2_day_1_block_b_assisted")!!.targetWeightKg!!, 1e-6)
            assertEquals(-15.0, restoredDb.sessionExecutionDao().allSets().first { it.id == "set-neg" }.actualWeightKg!!, 1e-6)
            assertEquals(0.0, restoredDb.sessionExecutionDao().allSets().first { it.id == "set-zero" }.actualWeightKg!!, 1e-6)
            assertNull(restoredDb.workoutPlanDao().exercise("ex_copenhagen_plank")!!.latestWeightKg)
        } finally {
            restoredDb.close()
        }
    }

    @Test
    fun legacyTemplateUpgradesSmoothlyWithoutLosingHistoryOrUserWeights() = runTest {
        val planDao = database.workoutPlanDao()
        val sessionDao = database.sessionExecutionDao()

        // 模拟旧版 4 天 / 13 块模板 + 用户修改权重 + 历史记录 + 自定义训练日
        planDao.insertExercises(
            listOf(
                ExerciseMasterEntity("ex_incline_db_press", "上斜哑铃卧推", MetricType.WEIGHT_REPS, Laterality.BILATERAL, latestWeightKg = 14.0, muscleGroup = "CHEST"),
                ExerciseMasterEntity("ex_db_rdl", "哑铃罗马尼亚硬拉", MetricType.WEIGHT_REPS, Laterality.BILATERAL, latestWeightKg = 32.5, muscleGroup = "LEGS"),
                ExerciseMasterEntity("ex_wide_chest_supported_row", "宽距胸托器械划船", MetricType.WEIGHT_REPS, Laterality.BILATERAL, latestWeightKg = 28.0, muscleGroup = "BACK"),
                ExerciseMasterEntity("ex_kneeling_shoulder_brake", "跪姿上肢推举制动", MetricType.WEIGHT_REPS, Laterality.BILATERAL, latestWeightKg = 5.0, muscleGroup = "SHOULDERS"),
                ExerciseMasterEntity("ex_half_kneeling_hay_bale_rotation", "半跪姿捆草核心旋转", MetricType.WEIGHT_REPS, Laterality.UNILATERAL, "/侧", latestWeightKg = 8.0, muscleGroup = "CORE"),
                ExerciseMasterEntity("ex_single_leg_rdl_b_stance", "B站姿单腿硬拉", MetricType.WEIGHT_REPS, Laterality.UNILATERAL, "/侧", latestWeightKg = 12.0, muscleGroup = "LEGS")
            )
        )
        listOf(
            WorkoutDayEntity("v2_day_1", "上肢 A", "旧版副标题", 1),
            WorkoutDayEntity("v2_day_2", "下肢 A", "旧版副标题", 2),
            WorkoutDayEntity("v2_day_3", "上肢 B", "旧版副标题", 3),
            WorkoutDayEntity("v2_day_4", "下肢 B", "旧版副标题", 4),
            WorkoutDayEntity("v2_day_custom_user", "周末有氧", "自定义", 5)
        ).forEach { planDao.insertDay(it) }
        planDao.insertBlocks(
            listOf(
                WorkoutBlockEntity("v2_day_1_block_a", "v2_day_1", BlockType.TRISET, 3, 4, 90, 1),
                WorkoutBlockEntity("v2_day_2_block_4", "v2_day_2", BlockType.STRAIGHT, 3, 3, 90, 4),
                WorkoutBlockEntity("v2_day_4_block_4", "v2_day_4", BlockType.SUPERSET, 3, 3, 90, 4)
            )
        )
        planDao.insertSlots(
            listOf(
                BlockExerciseEntity("v2_day_1_block_a_A2", "v2_day_1_block_a", "ex_incline_db_press", "A2", 14.0, 8, 8, sortOrder = 2)
            )
        )
        sessionDao.insertSessionIgnore(
            WorkoutSessionEntity("old-sess", "v2_day_1", "上肢 A", SessionStatus.COMPLETED, 1000L, 2000L, 2000L)
        )
        sessionDao.insertSetIgnore(
            LoggedSetEntity(
                id = "old-set",
                sessionId = "old-sess",
                exerciseId = "ex_incline_db_press",
                exerciseNameSnapshot = "上斜哑铃卧推",
                blockIdSnapshot = "v2_day_1_block_a",
                blockLabelSnapshot = "A组",
                blockTypeSnapshot = BlockType.TRISET,
                primaryMetricSnapshot = MetricType.WEIGHT_REPS,
                lateralitySnapshot = Laterality.BILATERAL,
                roundIndex = 1,
                isClusterSet = false,
                actualWeightKg = 14.0,
                actualReps = 8,
                completedAt = 1500L
            )
        )

        val seeder = V2DatabaseSeeder(database)
        assertTrue(seeder.seedIfNeeded())

        // 历史记录完好保留
        assertEquals(1, sessionDao.allSessions().size)
        assertEquals(1, sessionDao.allSets().size)
        assertEquals("ex_incline_db_press", sessionDao.allSets().single().exerciseId)
        // 自定义训练日完好保留
        assertNotNull(planDao.dayWithBlocks("v2_day_custom_user"))
        // 保留动作的用户权重不被覆盖
        assertEquals(32.5, planDao.exercise("ex_db_rdl")!!.latestWeightKg!!, 1e-6)
        // 5 个被替换旧动作保留并标记为已归档
        assertTrue(SeedPlan.ARCHIVED_EXERCISE_IDS.all { planDao.exercise(it)!!.isArchived })
        // 7 个新动作已新增且未归档
        assertTrue(SeedPlan.NEW_EXERCISE_IDS.all { !planDao.exercise(it)!!.isArchived })
        // 新模板结构精确匹配
        assertEquals(14, planDao.allBlocks().size)
        assertEquals(22, planDao.allSlots().size)
        assertEquals(27, planDao.allExercises().size)
        assertEquals("肩关节热身 + 杠铃卧推超级组 + 补强三连组", planDao.dayWithBlocks("v2_day_1")!!.day.subtitle)

        // 幂等：删除新槽位后再次执行 seedIfNeeded 不得复活
        planDao.deleteSlot("v2_day_1_block_1_1")
        assertFalse(seeder.seedIfNeeded())
        assertNull(planDao.slot("v2_day_1_block_1_1"))
    }
}
