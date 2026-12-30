package com.suyi.fit

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.suyi.fit.data.FitDatabase
import com.suyi.fit.data.PlanRepository
import com.suyi.fit.data.SessionRepository
import com.suyi.fit.data.SettingsRepository
import com.suyi.fit.data.FitnessSettings
import com.suyi.fit.data.backup.BackupService
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.data.entity.WorkoutSessionEntity
import com.suyi.fit.data.seed.V2DatabaseSeeder
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlateMath
import com.suyi.fit.domain.SessionStatus
import com.suyi.fit.domain.fsm.WorkoutFsm
import com.suyi.fit.platform.FakeMonotonicClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Fit30DataTest {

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

    private fun setEntity(
        id: String,
        sessionId: String,
        exerciseId: String,
        name: String,
        blockId: String,
        laterality: Laterality = Laterality.BILATERAL,
        weight: Double?,
        reps: Int?,
        completedAt: Long,
        rpe: Int? = null
    ) = LoggedSetEntity(
        id = id,
        sessionId = sessionId,
        exerciseId = exerciseId,
        exerciseNameSnapshot = name,
        blockIdSnapshot = blockId,
        blockLabelSnapshot = "A组",
        blockTypeSnapshot = BlockType.STRAIGHT,
        primaryMetricSnapshot = MetricType.WEIGHT_REPS,
        lateralitySnapshot = laterality,
        roundIndex = 1,
        isClusterSet = false,
        clusterSplitsDone = null,
        actualWeightKg = weight,
        actualReps = reps,
        actualDurationSec = null,
        actualDistanceMeters = null,
        isWarmup = false,
        completedAt = completedAt,
        rpe = rpe
    )

    @Test
    fun migration2To3PreservesSetsAndBackfillsMuscleGroups() {
        val dbName = "migration-test-2-3"
        val helper = MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            FitDatabase::class.java,
            emptyList(),
            FrameworkSQLiteOpenHelperFactory()
        )
        helper.createDatabase(dbName, 2).apply {
            execSQL(
                """
                INSERT INTO workout_sessions (
                    id, day_id_snapshot, day_title_snapshot, status, started_at, last_active_at,
                    active_round_index, active_slot_index, cluster_stage
                ) VALUES ('sess-v2', 'v2_day_1', '上肢 A', 'COMPLETED', 1000, 2000, 1, 2, 0)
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
                    'set-v2', 'sess-v2', 'ex_incline_db_press', '上斜哑铃卧推', 'v2_day_1_block_a',
                    'A组', 'TRISET', 'WEIGHT_REPS', 'BILATERAL', 1, 0, 22.5, 8, 0, 1500
                )
                """.trimIndent()
            )
            execSQL(
                "INSERT INTO exercises_master (id, name, primary_metric, laterality, is_archived) " +
                    "VALUES ('ex_incline_db_press', '上斜哑铃卧推', 'WEIGHT_REPS', 'BILATERAL', 0)"
            )
            execSQL(
                "INSERT INTO exercises_master (id, name, primary_metric, laterality, is_archived) " +
                    "VALUES ('ex_custom_unknown', '自定义', 'WEIGHT_REPS', 'BILATERAL', 0)"
            )
            close()
        }
        val migrated = helper.runMigrationsAndValidate(dbName, 3, true, FitDatabase.MIGRATION_2_3)
        migrated.query("SELECT id, rpe FROM logged_sets WHERE id = 'set-v2'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("set-v2", cursor.getString(0))
            assertTrue(cursor.isNull(1))
        }
        migrated.query("SELECT muscle_group FROM exercises_master WHERE id = 'ex_incline_db_press'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("CHEST", cursor.getString(0))
        }
        migrated.query("SELECT muscle_group FROM exercises_master WHERE id = 'ex_custom_unknown'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("OTHER", cursor.getString(0))
        }
        migrated.close()
    }

    @Test
    fun backupRoundTripPreservesRpeAndMuscleGroup() = runTest {
        V2DatabaseSeeder(database).seedIfNeeded()
        val t = 1_765_700_000_000L
        val sessionDao = database.sessionExecutionDao()
        sessionDao.upsertSession(
            WorkoutSessionEntity(
                id = "sess-rpe",
                dayIdSnapshot = "v2_day_1",
                dayTitleSnapshot = "上肢 A",
                status = SessionStatus.COMPLETED,
                startedAt = t,
                lastActiveAt = t + 1000,
                finishedAt = t + 600_000
            )
        )
        sessionDao.insertSetIgnore(
            setEntity(
                id = "set-rpe", sessionId = "sess-rpe", exerciseId = "ex_incline_db_press",
                name = "上斜哑铃卧推", blockId = "v2_day_1_block_a", weight = 20.0, reps = 8,
                completedAt = t + 1000, rpe = 8
            )
        )
        val payload = BackupService(context, database).exportJson()
        assertTrue(payload.contains("muscleGroup"))
        assertTrue(payload.contains("\"rpe\":8"))
        val second = Room.inMemoryDatabaseBuilder(context, FitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            V2DatabaseSeeder(second).seedIfNeeded()
            val report = BackupService(context, second).importJson(payload, overwriteTemplates = true)
            assertTrue(report.error, report.success)
            val restored = second.sessionExecutionDao().allSets().first { it.id == "set-rpe" }
            assertEquals(8, restored.rpe)
            assertEquals("CHEST", second.workoutPlanDao().exercise("ex_incline_db_press")!!.muscleGroup)
        } finally {
            second.close()
        }
    }

    @Test
    fun insightQueriesAggregateVolumeMuscleGroupsAndLastTrained() = runTest {
        V2DatabaseSeeder(database).seedIfNeeded()
        val t = 1_765_700_000_000L
        val sessionDao = database.sessionExecutionDao()
        sessionDao.upsertSession(
            WorkoutSessionEntity(
                id = "sess-insight",
                dayIdSnapshot = "v2_day_1",
                dayTitleSnapshot = "上肢 A",
                status = SessionStatus.COMPLETED,
                startedAt = t,
                lastActiveAt = t + 2000,
                finishedAt = t + 2000
            )
        )
        sessionDao.insertSetIgnore(
            setEntity(
                id = "i1", sessionId = "sess-insight", exerciseId = "ex_incline_db_press",
                name = "上斜哑铃卧推", blockId = "v2_day_1_block_a", weight = 20.0, reps = 8,
                completedAt = t + 1000
            )
        )
        sessionDao.insertSetIgnore(
            setEntity(
                id = "i2", sessionId = "sess-insight", exerciseId = "ex_db_rdl",
                name = "哑铃罗马尼亚硬拉", blockId = "v2_day_2_block_3", weight = 25.0, reps = 8,
                completedAt = t + 2000
            )
        )
        val dao = database.telemetryAndHistoryDao()
        val weekly = dao.weeklyVolume(0L)
        assertEquals(1, weekly.size)
        assertEquals(360.0, weekly.first().volumeKg, 1e-6)
        assertEquals(1, weekly.first().sessions)
        assertEquals(2, weekly.first().sets)

        val muscle = dao.muscleGroupVolume(0L).associateBy { it.muscleGroup }
        assertEquals(1, muscle["CHEST"]!!.sets)
        assertEquals(160.0, muscle["CHEST"]!!.volumeKg, 1e-6)
        assertEquals(1, muscle["LEGS"]!!.sets)
        assertEquals(200.0, muscle["LEGS"]!!.volumeKg, 1e-6)

        val last = dao.lastTrainedByDay()
        assertEquals(1, last.size)
        assertEquals("v2_day_1", last.first().dayId)
        assertEquals(t, last.first().lastAt)
    }

    @Test
    fun rpeFlowsThroughCompleteSetAndPersists() = runTest {
        V2DatabaseSeeder(database).seedIfNeeded()
        val clock = FakeMonotonicClock()
        val repo = SessionRepository(
            dao = database.sessionExecutionDao(),
            planRepository = PlanRepository(database.workoutPlanDao()),
            clock = clock
        )
        val state = repo.newSession("v2_day_1")!!
        repo.handle(
            state,
            WorkoutFsm.Action.CompleteSet(
                weightKg = 20.0,
                reps = 10,
                durationSec = null,
                distanceMeters = null,
                elapsedNow = clock.elapsedRealtimeMs(),
                wallNow = clock.wallClockMs(),
                rpe = 8
            )
        )
        val saved = database.sessionExecutionDao().allSets().single()
        assertEquals(8, saved.rpe)
        assertEquals("SHOULDERS", database.workoutPlanDao().exercise("ex_kneeling_shoulder_circle")!!.muscleGroup)
    }

    @Test
    fun settingsRepositoryNormalizesAndPersists() {
        val repo = SettingsRepository(context)
        repo.update(
            FitnessSettings(
                weeklyGoal = 99,
                barWeightKg = -5.0,
                availablePlatesKg = emptyList(),
                keepScreenOnByDefault = true,
                hapticsEnabled = false
            )
        )
        val s = repo.settings.value
        assertEquals(14, s.weeklyGoal)
        assertEquals(0.0, s.barWeightKg, 1e-6)
        assertEquals(PlateMath.DEFAULT_PLATES, s.availablePlatesKg)
        assertTrue(s.keepScreenOnByDefault)
        assertFalse(s.hapticsEnabled)

        val reloaded = SettingsRepository(context).settings.value
        assertEquals(14, reloaded.weeklyGoal)
        assertEquals(s.availablePlatesKg, reloaded.availablePlatesKg)
        assertFalse(reloaded.hapticsEnabled)
    }

    @Test
    fun seedingDoesNotResurrectDeletedDefaults() = runTest {
        val seeder = V2DatabaseSeeder(database)
        assertTrue(seeder.seedIfNeeded())
        val plan = database.workoutPlanDao()
        val removed = plan.allSlots().first()
        plan.deleteSlot(removed.id)
        assertFalse(seeder.seedIfNeeded())
        assertEquals(null, plan.slot(removed.id))
        assertEquals(21, plan.allSlots().size)
    }

    @Test
    fun emptyAndWarmupOnlySessionsDoNotAdvanceRecommendationsOrWeeks() = runTest {
        val history = database.sessionExecutionDao()
        val dao = database.telemetryAndHistoryDao()
        val session = WorkoutSessionEntity("zero", "d", "训练日", SessionStatus.COMPLETED, 1000L, 1000L)
        history.upsertSession(session)
        assertTrue(dao.lastTrainedByDay().isEmpty())
        val set = setEntity("w", "zero", "exercise", "划船", "b",
            weight = 50.0, reps = 8, completedAt = 2000L)
        history.insertSetIgnore(set.copy(isWarmup = true))
        assertTrue(dao.observeTrainingWeeks().first().isEmpty())
        assertTrue(dao.weeklyVolume(0L).isEmpty())
        assertTrue(dao.observeLastTrainedByDay().first().isEmpty())
        history.updateSet(set)
        assertEquals(1, dao.observeTrainingWeeks().first().size)
        assertEquals(1000L, dao.observeLastTrainedByDay().first().single().lastAt)
    }

    @Test
    fun monthQueryIncludesOldSessionsBeyondRecentThreeHundred() = runTest {
        val history = database.sessionExecutionDao()
        val dao = database.telemetryAndHistoryDao()
        for (i in 1..302) {
            val id = "m-$i"
            val started = i * 1000L
            val status = if (i == 2) SessionStatus.ACTIVE else SessionStatus.COMPLETED
            history.upsertSession(WorkoutSessionEntity(id, "d", "训练日", status, started, started))
            history.insertSetIgnore(setEntity(id, id, "exercise", "深蹲", "b",
                weight = 30.0, reps = 10, completedAt = started + 100))
        }
        assertEquals("m-1", dao.observeMonthTimeline(0, 2000).first().single().id)
        assertEquals(1, dao.calendarDays(0, 2000).single().sessionCount)
        assertEquals(300, dao.observeMonthTimeline(2001, 302000).first().size)
    }

    @Test
    fun malformedBackupRollsBackEarlierChanges() = runTest {
        V2DatabaseSeeder(database).seedIfNeeded()
        val plan = database.workoutPlanDao()
        val before = plan.allDaysIncludingArchived()
        val text = """
            {"format":"fit-v2-backup","version":2,
             "template":{"days":[{"id":"v2_day_1","title":"不应保留"}]},
             "sets":[{"id":"bad","exerciseId":"e","sessionId":"missing","completedAt":123}]}
        """.trimIndent()
        assertFalse(BackupService(context, database).importJson(text).success)
        assertEquals(before, plan.allDaysIncludingArchived())
        assertEquals(0, database.sessionExecutionDao().totalSetCount())
    }

    @Test
    fun logOnlyImportKeepsLocalTemplateAndDoesNotOpenForeignSession() = runTest {
        V2DatabaseSeeder(database).seedIfNeeded()
        val plan = database.workoutPlanDao()
        val before = plan.allDaysIncludingArchived()
        val text = """
            {"format":"fit-v2-backup","version":2,
             "template":{"days":[{"id":"foreign","title":"不应新增"}]},
             "sessions":[{"id":"s","startedAt":100,"status":"ACTIVE"}],
             "sets":[{"id":"a","exerciseId":"e","sessionId":"s","completedAt":123}]}
        """.trimIndent()
        val service = BackupService(context, database)
        assertTrue(service.importJson(text, overwriteTemplates = false).success)
        assertEquals(before, plan.allDaysIncludingArchived())
        assertEquals(null, database.sessionExecutionDao().resumableSession())
        assertEquals(0, service.importJson(text, overwriteTemplates = false).setsImported)
        assertEquals(1, database.sessionExecutionDao().totalSetCount())
    }

    @Test
    fun migration3To4PreservesSessionsAndAddsExecutionSnapshot() {
        val dbName = "migration-test-3-4"
        val helper = MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            FitDatabase::class.java,
            emptyList(),
            FrameworkSQLiteOpenHelperFactory()
        )
        helper.createDatabase(dbName, 3).apply {
            execSQL(
                """
                INSERT INTO workout_sessions (
                    id, day_id_snapshot, day_title_snapshot, status, started_at, last_active_at,
                    active_round_index, active_slot_index, cluster_stage, pending_optional_round
                ) VALUES ('sess-v3', 'v2_day_1', '上肢 A', 'COMPLETED', 1000, 2000, 1, 2, 0, 0)
                """.trimIndent()
            )
            close()
        }
        val migrated = helper.runMigrationsAndValidate(dbName, 4, true, FitDatabase.MIGRATION_3_4)
        migrated.query("SELECT id, execution_state_json FROM workout_sessions WHERE id = 'sess-v3'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("sess-v3", cursor.getString(0))
            assertTrue(cursor.isNull(1))
        }
        migrated.close()
    }

    @Test
    fun migration4To5CreatesAiPlanRevisionsTableSafely() {
        val dbName = "migration-test-4-5"
        val helper = MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            FitDatabase::class.java,
            emptyList(),
            FrameworkSQLiteOpenHelperFactory()
        )
        helper.createDatabase(dbName, 4).apply {
            execSQL(
                """
                INSERT INTO workout_sessions (
                    id, day_id_snapshot, day_title_snapshot, status, started_at, last_active_at,
                    active_round_index, active_slot_index, cluster_stage, pending_optional_round
                ) VALUES ('sess-v4', 'v2_day_1', '上肢 A', 'COMPLETED', 1000, 2000, 1, 2, 0, 0)
                """.trimIndent()
            )
            close()
        }
        val migrated = helper.runMigrationsAndValidate(dbName, 5, true, FitDatabase.MIGRATION_4_5)
        migrated.query("SELECT id FROM workout_sessions WHERE id = 'sess-v4'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("sess-v4", cursor.getString(0))
        }
        migrated.query("SELECT COUNT(*) FROM ai_plan_revisions").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        migrated.close()
    }

    @Test
    fun migration5To6CreatesVideoReportsTableSafely() {
        val dbName = "migration-test-5-6"
        val helper = MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            FitDatabase::class.java,
            emptyList(),
            FrameworkSQLiteOpenHelperFactory()
        )
        helper.createDatabase(dbName, 5).apply {
            execSQL(
                """
                INSERT INTO workout_sessions (
                    id, day_id_snapshot, day_title_snapshot, status, started_at, last_active_at,
                    active_round_index, active_slot_index, cluster_stage, pending_optional_round
                ) VALUES ('sess-v5', 'v2_day_1', '上肢 A', 'COMPLETED', 1000, 2000, 1, 2, 0, 0)
                """.trimIndent()
            )
            close()
        }
        val migrated = helper.runMigrationsAndValidate(dbName, 6, true, FitDatabase.MIGRATION_5_6)
        migrated.query("SELECT id FROM workout_sessions WHERE id = 'sess-v5'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("sess-v5", cursor.getString(0))
        }
        migrated.query("SELECT COUNT(*) FROM set_video_reports").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        migrated.close()
    }

    @Test
    fun migration6To7PreservesRecordsAndSeparatesAbortedSessions() {
        val name = "migration-test-6-7"
        val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(),
            FitDatabase::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory())
        helper.createDatabase(name, 6).apply {
            for (status in listOf("ABORTED", "COMPLETED", "PAUSED")) {
                execSQL("""
                    INSERT INTO workout_sessions (id,day_id_snapshot,day_title_snapshot,status,started_at,
                       last_active_at,active_round_index,active_slot_index,cluster_stage)
                    VALUES ('$status','day','训练日','$status',1234,1234,0,0,0)
                """.trimIndent())
            }
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 7, true, FitDatabase.MIGRATION_6_7)
        db.query("SELECT status, excluded_from_stats FROM workout_sessions ORDER BY status").use {
            assertEquals(3, it.count)
            while (it.moveToNext()) assertEquals(if (it.getString(0) == "ABORTED") 1 else 0, it.getInt(1))
        }
        db.close()
    }

    @Test
    fun testSessionsAreReversibleAndNeverLeakIntoStatsPrOrRecommendations() = runTest {
        V2DatabaseSeeder(database).seedIfNeeded()
        val ex = "ex_incline_db_press"
        val history = database.sessionExecutionDao()
        val stats = database.telemetryAndHistoryDao()
        val repo = SessionRepository(history, PlanRepository(database.workoutPlanDao()), FakeMonotonicClock())
        val session = WorkoutSessionEntity("real", "day", "正常训练", SessionStatus.COMPLETED, 1000L, 1100L)
        val set = setEntity("real", "real", ex, "卧推", "b", weight = 10.0, reps = 8, completedAt = 1100L)
        history.upsertSession(session)
        history.insertSetIgnore(set)
        for (status in SessionStatus.entries) {
            history.upsertSession(WorkoutSessionEntity(status.name, "d2", "模拟记录", status, 1500L, 1600L))
            history.insertSetIgnore(set.copy(id = status.name, sessionId = status.name,
                actualWeightKg = 90.0, completedAt = 1600L))
        }
        history.upsertSession(session.copy(id = "warmup"))
        history.insertSetIgnore(set.copy(id = "warmup", sessionId = "warmup", isWarmup = true))
        repo.setExcluded("COMPLETED", true)
        assertEquals(4, stats.observeTimeline(10).first().size)
        assertEquals(1, stats.calendarDays(0, 3000).single().sessionCount)
        assertEquals(1, stats.observeCalendarDays(0, 3000).first().single().setCount)
        assertEquals(80.0, stats.weeklyVolume(0).single().volumeKg, 0.001)
        assertEquals(1, stats.observeMuscleGroupVolume(0).first().single().sets)
        assertEquals("day", stats.lastTrainedByDay().single().dayId)
        assertEquals(1, stats.prSummary(ex).totalSets)
        assertEquals(0, stats.prSummaryExcludingSession(ex, "real").totalSets)
        assertEquals(1, stats.observeExerciseLibrary().first().single { it.exerciseId == ex }.totalWorkingSets)
        assertEquals("real", stats.lastSessionSets(ex).single().sessionId)
        assertEquals("real", stats.recentWorkingSets(ex).single().sessionId)
        assertEquals(10.0, database.workoutPlanDao().exercise(ex)!!.latestWeightKg!!, 0.001)
        assertFalse(stats.telemetry(ex, 0).single().setsBrief.orEmpty().contains("90kg"))
        val backup = BackupService(context, database)
        assertFalse(backup.exportMarkdown().contains("模拟记录"))
        val json = backup.exportJson()
        history.deleteSession("COMPLETED")
        assertTrue(backup.importJson(json).success)
        assertTrue(history.session("COMPLETED")!!.excludedFromStats)
        repo.setExcluded("COMPLETED", false)
        assertEquals(2, stats.prSummary(ex).totalSets)
        assertEquals(90.0, database.workoutPlanDao().exercise(ex)!!.latestWeightKg!!, 0.001)
        repo.updateSet(history.loggedSet("COMPLETED")!!.copy(actualWeightKg = 45.0))
        assertEquals(45.0, database.workoutPlanDao().exercise(ex)!!.latestWeightKg!!, 0.001)
        repo.deleteSession("COMPLETED")
        assertEquals(10.0, database.workoutPlanDao().exercise(ex)!!.latestWeightKg!!, 0.001)
    }
}
