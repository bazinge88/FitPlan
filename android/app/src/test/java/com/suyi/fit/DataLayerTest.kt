package com.suyi.fit

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.suyi.fit.data.FitDatabase
import com.suyi.fit.data.backup.BackupService
import com.suyi.fit.data.backup.LegacyV1Importer
import com.suyi.fit.data.seed.SeedPlan
import com.suyi.fit.data.seed.V2DatabaseSeeder
import com.suyi.fit.domain.MetricType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DataLayerTest {

    private lateinit var database: FitDatabase
    private lateinit var context: Context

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
    fun seedingIsIdempotentAndComplete() = runTest {
        val seeder = V2DatabaseSeeder(database)
        seeder.seedIfNeeded()
        val firstDays = database.workoutPlanDao().allDays()
        val firstSlots = database.workoutPlanDao().allSlots()
        val firstExercises = database.workoutPlanDao().allExercises()

        // 重复注入：行数必须完全不变
        seeder.seedIfNeeded()
        seeder.seedIfNeeded()

        assertEquals(4, database.workoutPlanDao().allDays().size)
        assertEquals(firstDays.size, database.workoutPlanDao().allDays().size)
        assertEquals(14, database.workoutPlanDao().allBlocks().size)
        assertEquals(22, database.workoutPlanDao().allSlots().size)
        assertEquals(27, database.workoutPlanDao().allExercises().size)
        assertEquals(22, database.workoutPlanDao().allExercises().count { !it.isArchived })
        assertEquals(5, database.workoutPlanDao().allExercises().count { it.isArchived })
        assertEquals(firstSlots.size, database.workoutPlanDao().allSlots().size)
        assertEquals(firstExercises.size, database.workoutPlanDao().allExercises().size)

        // 3 处缺省负重 + 明确区分 null 与 0.0
        val nullWeightSlots = database.workoutPlanDao().allSlots().filter { it.targetWeightKg == null }
        assertEquals(SeedPlan.EXPECTED_NULL_WEIGHT_SLOTS, nullWeightSlots.size)
        assertEquals(0.0, database.workoutPlanDao().exercise("ex_chin_up_isometric_hold")!!.latestWeightKg!!, 1e-6)
        assertEquals(0.0, database.workoutPlanDao().exercise("ex_elevated_pushup_isometric")!!.latestWeightKg!!, 1e-6)
        assertNull(database.workoutPlanDao().exercise("ex_copenhagen_plank")!!.latestWeightKg)
        assertEquals(0.0, database.workoutPlanDao().exercise("ex_single_arm_farmer_carry")!!.latestWeightKg!!, 1e-6)
        assertEquals(0.0, database.workoutPlanDao().exercise("ex_half_kneeling_hay_bale_rotation")!!.latestWeightKg!!, 1e-6)
        assertTrue(SeedPlan.ARCHIVED_EXERCISE_IDS.all { database.workoutPlanDao().exercise(it)!!.isArchived })
        assertTrue(SeedPlan.NEW_EXERCISE_IDS.all { !database.workoutPlanDao().exercise(it)!!.isArchived })
    }

    @Test
    fun telemetryCalibratesUnilateralVolumeAndComputesE1Rm() = runTest {
        V2DatabaseSeeder(database).seedIfNeeded()
        val sessionDao = database.sessionExecutionDao()
        val session = com.suyi.fit.data.entity.WorkoutSessionEntity(
            id = "sess-1",
            dayIdSnapshot = "v2_day_1",
            dayTitleSnapshot = "上肢 A",
            status = com.suyi.fit.domain.SessionStatus.COMPLETED,
            startedAt = 1_700_000_000_000L,
            lastActiveAt = 1_700_000_100_000L,
            finishedAt = 1_700_000_100_000L
        )
        sessionDao.insertSessionIgnore(session)
        val base = com.suyi.fit.data.entity.LoggedSetEntity(
            id = "set-a",
            sessionId = "sess-1",
            exerciseId = "ex_single_arm_db_row_bench",
            exerciseNameSnapshot = "手扶凳单臂哑铃划船",
            blockIdSnapshot = "v2_day_1_block_a",
            blockLabelSnapshot = "A组",
            blockTypeSnapshot = com.suyi.fit.domain.BlockType.TRISET,
            primaryMetricSnapshot = MetricType.WEIGHT_REPS,
            lateralitySnapshot = com.suyi.fit.domain.Laterality.UNILATERAL,
            roundIndex = 1,
            isClusterSet = false,
            actualWeightKg = 15.0,
            actualReps = 8,
            isWarmup = false,
            completedAt = 1_700_000_010_000L
        )
        sessionDao.insertSetIgnore(base)
        sessionDao.insertSetIgnore(base.copy(id = "set-b", completedAt = 1_700_000_020_000L))

        val points = database.telemetryAndHistoryDao().telemetry("ex_single_arm_db_row_bench", 0L)
        assertEquals(1, points.size)
        val point = points.first()
        assertEquals(15.0, point.topWeightKg!!, 1e-6)
        // Epley: 15 * (1 + 8/30) = 19.0
        assertEquals(19.0, point.estimated1RmKg!!, 1e-6)
        // 单侧 ×2：15kg × 8次 × 2组 × 2侧 = 480
        assertEquals(480.0, point.sessionVolumeKg, 1e-6)
        assertTrue(point.setsBrief.contains("15kg×8"))
        assertNotNull(database.telemetryAndHistoryDao().prSummary("ex_single_arm_db_row_bench").bestE1RmKg)
    }

    @Test
    fun legacyImportRoutesOverloadedRepsAndMapsSlots() = runTest {
        V2DatabaseSeeder(database).seedIfNeeded()
        val json = LEGACY_FIXTURE
        val report = LegacyV1Importer(database).import(json)
        assertTrue(report.error, report.success)
        assertEquals(2, report.sessionsImported)
        assertEquals(4, report.setsImported)

        val sets = database.sessionExecutionDao().allSets()
        val isometric = sets.first { it.exerciseId == "ex_chin_up_isometric_hold" }
        assertEquals(30, isometric.actualDurationSec)
        assertNull(isometric.actualReps)

        val distance = sets.first { it.exerciseId == "ex_single_arm_farmer_carry" }
        assertEquals(30.0, distance.actualDistanceMeters!!, 1e-6)
        assertNull(distance.actualReps)

        val reps = sets.first { it.exerciseId == "ex_incline_db_press" }
        assertEquals(8, reps.actualReps)
        assertNull(reps.actualDurationSec)

        // 槽位 ID 必须映射到规范主档，而不是留成 v1 的 plan:day-1:d1-a2
        assertTrue(sets.none { it.exerciseId.startsWith("plan:") })
        assertEquals(2, sets.count { it.exerciseId == "ex_incline_db_press" })

        // 二次导入：幂等
        val again = LegacyV1Importer(database).import(json)
        assertTrue(again.success)
        assertEquals(0, again.setsImported)
        assertEquals(2, again.duplicateSessions)
        assertEquals(4, database.sessionExecutionDao().totalSetCount())
    }

    @Test
    fun backupRoundTripPreservesEverything() = runTest {
        V2DatabaseSeeder(database).seedIfNeeded()
        LegacyV1Importer(database).import(LEGACY_FIXTURE)
        val service = BackupService(context, database)
        val payload = service.exportJson()

        val second = Room.inMemoryDatabaseBuilder(context, FitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val report = BackupService(context, second).importJson(payload)
            assertTrue(report.error, report.success)
            assertEquals(
                database.sessionExecutionDao().totalSetCount(),
                second.sessionExecutionDao().totalSetCount()
            )
            assertEquals(27, second.workoutPlanDao().allExercises().size)
            // 恢复后曲线立即可用
            val points = second.telemetryAndHistoryDao().telemetry("ex_incline_db_press", 0L)
            assertEquals(1, points.size)
        } finally {
            second.close()
        }
    }

    @Test
    fun v2BackupRestoreOverwritesBuiltInTemplateEditsWithoutCascadeLoss() = runTest {
        V2DatabaseSeeder(database).seedIfNeeded()
        // 用户修改内置第 1 天第 1 块轮次与槽位重量，并归档第 4 天
        val day1BlockA = database.workoutPlanDao().blocksForDay("v2_day_1").first().block
        database.workoutPlanDao().updateBlockRounds(day1BlockA.id, 4, 5)
        val firstSlot = database.workoutPlanDao().slotsForBlock(day1BlockA.id).first()
        database.workoutPlanDao().updateSlotWeight(firstSlot.id, 42.5)
        database.workoutPlanDao().archiveDay("v2_day_4")

        val payload = BackupService(context, database).exportJson()

        // 模拟换机：新库已先跑完 Seeder 写入默认 4 天模板
        val second = Room.inMemoryDatabaseBuilder(context, FitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            V2DatabaseSeeder(second).seedIfNeeded()
            val report = BackupService(context, second).importJson(payload, overwriteTemplates = true)
            assertTrue(report.error, report.success)

            val restoredBlock = second.workoutPlanDao().block(day1BlockA.id)!!
            assertEquals(4, restoredBlock.targetRoundsMin)
            assertEquals(5, restoredBlock.targetRoundsMax)
            val restoredSlot = second.workoutPlanDao().slotsForBlock(day1BlockA.id).first { it.id == firstSlot.id }
            assertEquals(42.5, restoredSlot.targetWeightKg!!, 1e-6)
            // 验证所有内置槽位未被 CASCADE 误删
            assertEquals(22, second.workoutPlanDao().allSlots().size)
            // 验证归档状态被忠实恢复
            assertEquals(3, second.workoutPlanDao().allDays().size)
            assertEquals(4, second.workoutPlanDao().allDaysIncludingArchived().size)
        } finally {
            second.close()
        }
    }

    @Test
    fun migration1To2PreservesExistingSessionsAndSets() {
        val dbName = "migration-test-1-2"
        val helper = MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            FitDatabase::class.java,
            emptyList(),
            FrameworkSQLiteOpenHelperFactory()
        )
        helper.createDatabase(dbName, 1).apply {
            execSQL(
                """
                INSERT INTO workout_sessions (
                    id, day_id_snapshot, day_title_snapshot, status, started_at, last_active_at,
                    active_round_index, active_slot_index, cluster_stage
                ) VALUES ('sess-v1', 'v2_day_1', '上肢 A', 'ACTIVE', 1000, 2000, 1, 2, 0)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO logged_sets (
                    id, session_id, exercise_id, exercise_name_snapshot, block_id_snapshot,
                    block_label_snapshot, block_type_snapshot, primary_metric_snapshot,
                    laterality_snapshot, round_index, is_cluster_set, actual_weight_kg,
                    actual_reps, is_warmup, completed_at
                ) VALUES (
                    'set-v1', 'sess-v1', 'ex_incline_db_press', '上斜哑铃卧推', 'v2_day_1_block_a',
                    'A组', 'TRISET', 'WEIGHT_REPS', 'BILATERAL', 1, 0, 22.5, 8, 0, 1500
                )
                """.trimIndent()
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(dbName, 2, true, FitDatabase.MIGRATION_1_2)
        migrated.query("SELECT id, pending_optional_round, completed_block_ids FROM workout_sessions WHERE id = 'sess-v1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("sess-v1", cursor.getString(0))
            assertEquals(0, cursor.getInt(1))
            assertTrue(cursor.isNull(2))
        }
        migrated.query("SELECT actual_weight_kg, actual_reps FROM logged_sets WHERE id = 'set-v1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(22.5, cursor.getDouble(0), 1e-6)
            assertEquals(8, cursor.getInt(1))
        }
        migrated.close()
    }

    @Test
    fun exerciseLibraryAggregatesPrsAndMarkdownExportsCleanly() = runTest {
        V2DatabaseSeeder(database).seedIfNeeded()
        LegacyV1Importer(database).import(LEGACY_FIXTURE)

        val library = database.telemetryAndHistoryDao().observeExerciseLibrary().first()
        // 22 个活跃动作 + 1 个含历史记录的归档动作（ex_incline_db_press）
        assertEquals(23, library.size)
        val press = library.first { it.exerciseId == "ex_incline_db_press" }
        assertEquals(2, press.totalWorkingSets)
        assertEquals(10.0, press.maxWeightKg!!, 1e-6)

        val md = BackupService(context, database).exportMarkdown()
        assertTrue(md.contains("# Fit 训练日志"))
        assertTrue(md.contains("上斜哑铃卧推"))
        assertTrue(md.contains("单手农夫行走"))
    }

    @Test
    fun templateCrudNeverMutatesHistoricalSnapshots() = runTest {
        V2DatabaseSeeder(database).seedIfNeeded()
        LegacyV1Importer(database).import(LEGACY_FIXTURE)
        val repo = com.suyi.fit.data.PlanRepository(database.workoutPlanDao())

        // 新建训练日、复用主档动作、修改动作名与群聚模式
        val customDayId = repo.createDay("核心强化", "周日补充")
        val day = repo.day(customDayId)!!
        assertEquals(1, day.blocks.size)
        val blockId = day.blocks.first().id
        repo.addSlotFromMaster(blockId, "ex_incline_db_press", 25.0)
        val slotId = repo.day(customDayId)!!.blocks.first().slots.first().id

        repo.updateSlotDetails(
            slotId = slotId,
            name = "上斜哑铃推举（改名）",
            metric = MetricType.WEIGHT_REPS,
            laterality = com.suyi.fit.domain.Laterality.BILATERAL,
            targetWeightKg = 27.5,
            repsMin = 6,
            repsMax = 8,
            clusterPattern = "5+3",
            intraRestSec = 20,
            durationMin = null,
            durationMax = null,
            distanceMeters = null,
            cueText = "控制离心",
            finalCueText = "最后一组力竭"
        )

        val updatedSlot = repo.day(customDayId)!!.blocks.first().slots.first()
        assertEquals("上斜哑铃推举（改名）", updatedSlot.name)
        assertEquals("5+3", updatedSlot.clusterPattern)
        assertEquals(20, updatedSlot.intraRestSec)

        // 铁律：历史快照里的 exercise_name_snapshot 绝不能被模板改名污染
        val historicalSets = database.sessionExecutionDao().allSets()
            .filter { it.exerciseId == "ex_incline_db_press" }
        assertTrue(historicalSets.isNotEmpty())
        assertTrue(historicalSets.all { it.exerciseNameSnapshot == "上斜哑铃卧推" })

        // 删除槽位、删除块、归档自定义日均正常；但不能归档最后一个活跃训练日
        repo.deleteSlot(slotId)
        assertTrue(repo.day(customDayId)!!.blocks.first().slots.isEmpty())
        repo.deleteBlock(blockId)
        assertTrue(repo.day(customDayId)!!.blocks.isEmpty())
        assertTrue(repo.archiveDay(customDayId))
    }

    companion object {
        /** 两个归档会话：一个含次数动作，一个含等长 + 距离动作。 */
        private val LEGACY_FIXTURE = """
        {
          "format": "fit-export",
          "version": 1,
          "exportedAt": "2026-01-02T08:00:00.000Z",
          "current": { "status": "IDLE", "dateKey": "2026-01-02" },
          "archives": [
            {
              "status": "ARCHIVED",
              "dateKey": "2026-01-01",
              "archivedAtMs": 1767261600000,
              "session": {
                "id": "v1-session-1",
                "dateKey": "2026-01-01",
                "startedAtMs": 1767254400000,
                "updatedAtMs": 1767261500000,
                "activeExerciseId": null,
                "plan": { "dayId": "day-1", "dayNumber": 1, "title": "上肢 A", "subtitle": "旧版" },
                "exercises": [
                  {
                    "id": "plan:day-1:d1-a2",
                    "name": "上斜哑铃卧推",
                    "plan": {
                      "dayId": "day-1", "blockId": "d1-a", "blockTitle": "A组", "blockKind": "triset",
                      "targetLabel": "8 次", "metric": "reps", "perSide": false, "rounds": 3, "bodyweight": false, "round": 1
                    },
                    "sets": [
                      { "id": "s1", "weightTenths": 100, "reps": 8, "completedAtMs": 1767254500000, "setIndex": 1 },
                      { "id": "s2", "weightTenths": 100, "reps": 8, "completedAtMs": 1767254800000, "setIndex": 2 }
                    ]
                  }
                ]
              }
            },
            {
              "status": "ARCHIVED",
              "dateKey": "2025-12-30",
              "archivedAtMs": 1767100000000,
              "session": {
                "id": "v1-session-2",
                "dateKey": "2025-12-30",
                "startedAtMs": 1767090000000,
                "updatedAtMs": 1767099900000,
                "activeExerciseId": null,
                "plan": { "dayId": "day-1", "dayNumber": 1, "title": "上肢 A", "subtitle": "旧版" },
                "exercises": [
                  {
                    "id": "plan:day-1:d1-b2",
                    "name": "引体屈臂悬垂",
                    "plan": {
                      "dayId": "day-1", "blockId": "d1-b", "blockTitle": "B组", "blockKind": "superset",
                      "targetLabel": "20-40 秒", "metric": "seconds", "perSide": false, "rounds": 3, "bodyweight": true, "round": 2
                    },
                    "sets": [
                      { "id": "s3", "weightTenths": 0, "reps": 30, "completedAtMs": 1767090100000, "setIndex": 1 }
                    ]
                  },
                  {
                    "id": "plan:day-4:d4-4-2",
                    "name": "单手农夫行走",
                    "plan": {
                      "dayId": "day-4", "blockId": "d4-4", "blockTitle": "4组", "blockKind": "superset",
                      "targetLabel": "30 米/侧", "metric": "meters", "perSide": true, "rounds": 3, "bodyweight": false, "round": 1
                    },
                    "sets": [
                      { "id": "s4", "weightTenths": 200, "reps": 30, "completedAtMs": 1767090200000, "setIndex": 1 }
                    ]
                  }
                ]
              }
            }
          ]
        }
        """.trimIndent()
    }
}
