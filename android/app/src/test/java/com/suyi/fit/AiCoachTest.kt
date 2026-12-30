package com.suyi.fit

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.suyi.fit.data.FitDatabase
import com.suyi.fit.data.PlanRepository
import com.suyi.fit.data.SessionRepository
import com.suyi.fit.data.ai.AiConfigRepository
import com.suyi.fit.data.ai.AiContextBuilder
import com.suyi.fit.data.ai.AiHttpTransport
import com.suyi.fit.data.ai.AiPlanApplier
import com.suyi.fit.data.ai.HttpResponse
import com.suyi.fit.data.ai.OpenAiCompatibleClient
import com.suyi.fit.data.backup.BackupService
import com.suyi.fit.data.seed.V2DatabaseSeeder
import com.suyi.fit.domain.ai.AiProposalValidator
import com.suyi.fit.domain.ai.AiValidationResult
import com.suyi.fit.domain.ai.ReadinessInput
import com.suyi.fit.domain.fsm.WorkoutFsm
import com.suyi.fit.platform.FakeMonotonicClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AiCoachTest {

    private lateinit var context: Context
    private lateinit var database: FitDatabase
    private lateinit var planRepo: PlanRepository

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, FitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        V2DatabaseSeeder(database).seedIfNeeded()
        planRepo = PlanRepository(database.workoutPlanDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun aiIsDisabledByDefaultAndApiKeyNeverLeaksToBackup() = runTest {
        val testKey = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
        val repo = AiConfigRepository(context) { testKey }
        assertFalse(repo.config.value.enabled)
        assertFalse(repo.config.value.hasApiKey)

        repo.updateSettings(
            enabled = true,
            baseUrl = "https://api.deepseek.com/v1/",
            modelName = "deepseek-chat",
            trainingPreference = "示例训练偏好",
            newApiKey = "mock-credential-for-unit-tests"
        )
        assertTrue(repo.config.value.enabled)
        assertTrue(repo.config.value.hasApiKey)
        assertEquals("mock-credential-for-unit-tests", repo.readApiKey())
        assertEquals("https://api.deepseek.com/v1", repo.config.value.normalizedBaseUrl())

        val backupJson = BackupService(context, database).exportJson()
        assertFalse(backupJson.contains("mock-credential-for-unit-tests"))
        val inaccessible = AiConfigRepository(context) { null }
        assertTrue(runCatching {
            inaccessible.updateSettings(baseUrl = "https://changed.invalid", newApiKey = "replacement")
        }.isFailure)
        assertTrue(runCatching { repo.updateSettings(baseUrl = "https://changed.invalid") }.isFailure)
        val reloaded = AiConfigRepository(context) { testKey }
        assertEquals("https://api.deepseek.com/v1", reloaded.config.value.baseUrl)
        assertEquals("mock-credential-for-unit-tests", reloaded.readApiKey())
        repo.clearApiKey()
        assertNull(repo.readApiKey())
    }

    @Test
    fun mockTransportSupportsModelsListTestAndFallbackChat() = runTest {
        var calls = 0
        val transport = AiHttpTransport { method, url, _, body ->
            calls++
            when {
                method == "GET" && url.endsWith("/models") ->
                    HttpResponse(200, """{"data":[{"id":"deepseek-chat"},{"id":"deepseek-reasoner"}]}""")
                method == "POST" && body?.contains("response_format") == true ->
                    HttpResponse(400, """{"error":{"message":"response_format not supported"}}""")
                else ->
                    HttpResponse(200, """{"choices":[{"message":{"content":"{\"explanation\":\"OK\",\"operations\":[]}"}}]}""")
            }
        }
        val client = OpenAiCompatibleClient(transport)
        val models = client.listModels("https://api.example.com/v1/", "mock-credential-for-unit-tests").getOrThrow()
        assertEquals(listOf("deepseek-chat", "deepseek-reasoner"), models)

        val structured = client.completeStructured(
            baseUrl = "https://api.example.com/v1",
            apiKey = "mock-credential-for-unit-tests",
            model = "deepseek-chat",
            systemPrompt = "sys",
            userPrompt = "usr"
        ).getOrThrow()
        assertTrue(structured.contains("explanation"))
        assertEquals(3, calls)
    }

    @Test
    fun validatorRejectsUnknownIdsAndClampsBounds() = runTest {
        val days = planRepo.observeDays().first()
        val invalid = AiProposalValidator.parseAndValidate(
            """{"explanation":"test","operations":[{"type":"UPDATE_BLOCK","blockId":"non_existent","roundsMin":2}]}""",
            days
        )
        assertTrue(invalid is AiValidationResult.Invalid)

        val firstBlock = days.first().blocks.first()
        val firstSlot = firstBlock.slots.first()
        val valid = AiProposalValidator.parseAndValidate(
            """
            ```json
            {
              "explanation": "睡眠不足，建议降低强度并减少组数",
              "operations": [
                {"type":"UPDATE_BLOCK","blockId":"${firstBlock.id}","roundsMin":2,"roundsMax":2,"restAfterRoundSec":120},
                {"type":"UPDATE_SLOT","slotId":"${firstSlot.id}","targetWeightKg":12.34,"repsMin":8,"repsMax":10}
              ]
            }
            ```
            """.trimIndent(),
            days
        )
        assertTrue(valid is AiValidationResult.Valid)
        val result = valid as AiValidationResult.Valid
        assertEquals(2, result.diffs.size)
        val slotOp = result.proposal.operations[1] as com.suyi.fit.domain.ai.AiPlanOperation.UpdateSlot
        assertEquals(12.5, slotOp.targetWeightKg!!, 1e-6)
    }

    @Test
    fun contextSummaryAndApplyThenRevertPreservesHistory() = runTest {
        val clock = FakeMonotonicClock(wall = 1_000L)
        val sessionRepo = SessionRepository(database.sessionExecutionDao(), planRepo, clock)
        var s = sessionRepo.newSession("v2_day_1")!!
        s = sessionRepo.handle(s, WorkoutFsm.Action.CompleteSet(20.0, 8, null, null, 1_000L, 1_000L, rpe = 8)).state
        sessionRepo.handle(s, WorkoutFsm.Action.FinishEarly(2_000L))

        val builder = AiContextBuilder(database, planRepo)
        val summary = builder.build(
            readiness = ReadinessInput(sleepQuality = 2, fatigueLevel = 4, availableMinutes = 30, sorenessNote = "下背微酸"),
            trainingPreference = "每周3-4练",
            nowMs = 3_000L
        )
        assertTrue(summary.payloadText.contains("睡眠质量: 2/5"))
        assertTrue(summary.payloadText.contains("可用时间: 30 分钟"))
        assertTrue(summary.payloadText.contains("近30天肌群容量"))
        assertTrue(summary.approxTokens > 0)

        val daysBefore = planRepo.observeDays().first()
        val firstBlock = daysBefore.first().blocks.first()
        val firstSlot = firstBlock.slots.first()
        val rawAi = """
            {
              "explanation": "安排减量训练并新增恢复日",
              "operations": [
                {"type":"UPDATE_BLOCK","blockId":"${firstBlock.id}","roundsMin":2,"roundsMax":2,"restAfterRoundSec":120},
                {"type":"REPLACE_SLOT","slotId":"${firstSlot.id}","newExerciseName":"弹力带肩外旋","metric":"WEIGHT_REPS","laterality":"BILATERAL","muscleGroup":"SHOULDERS","targetWeightKg":0,"repsMin":15,"repsMax":15},
                {"type":"CREATE_DAY","title":"减量恢复日","subtitle":"低强度技术维持","blocks":[{"blockType":"STRAIGHT","roundsMin":2,"roundsMax":2,"restAfterRoundSec":90,"slots":[{"exerciseName":"高脚杯深蹲","metric":"WEIGHT_REPS","laterality":"BILATERAL","muscleGroup":"LEGS","targetWeightKg":16.0,"repsMin":8,"repsMax":8}]}]}
              ]
            }
        """.trimIndent()
        val valid = AiProposalValidator.parseAndValidate(rawAi, daysBefore) as AiValidationResult.Valid
        val applier = AiPlanApplier(database)
        assertTrue(applier.applyProposal("睡眠不好减量", valid.proposal, valid.diffs, nowMs = 5_000L).isSuccess)

        val daysAfter = planRepo.observeDays().first()
        assertEquals(5, daysAfter.size)
        assertEquals(2, daysAfter.first().blocks.first().roundsMin)
        assertEquals("弹力带肩外旋", daysAfter.first().blocks.first().slots.first().name)
        // 历史快照绝不被污染
        assertEquals(1, database.sessionExecutionDao().allSets().size)

        // 撤回修改，精准恢复原计划（含删除新建训练日）
        assertTrue(applier.revertLastRevision().isSuccess)
        val daysReverted = planRepo.observeDays().first()
        assertEquals(4, daysReverted.size)
        assertEquals(firstBlock.roundsMin, daysReverted.first().blocks.first().roundsMin)
        assertEquals(firstSlot.name, daysReverted.first().blocks.first().slots.first().name)
        assertNull(applier.latestRevision())
    }

    @Test
    fun realSessionSurvivesTestWorkoutAndDefaultReadinessIsNotEvidence() = runTest {
        val clock = FakeMonotonicClock()
        val sessions = SessionRepository(database.sessionExecutionDao(), planRepo, clock)
        for (kg in listOf(20.0, 95.0)) {
            val state = sessions.newSession("v2_day_1")!!
            val logged = sessions.handle(state, WorkoutFsm.Action.CompleteSet(kg, 8, null, null,
                clock.elapsedRealtimeMs(), clock.wallClockMs())).state
            sessions.handle(logged, if (kg == 20.0) WorkoutFsm.Action.FinishEarly(clock.wallClockMs())
                else WorkoutFsm.Action.Abort(clock.wallClockMs()))
            clock.advance(1000L)
        }
        val preview = AiContextBuilder(database, planRepo).build(ReadinessInput(), "",
            clock.wallClockMs(), "有效视频", readinessConfirmed = false, recommendedDayId = "v2_day_3")
        assertEquals(20.0, planRepo.latestWeight("ex_kneeling_shoulder_circle")!!, 0.01)
        assertTrue(preview.payloadText.contains("共 1 次，1 组"))
        assertTrue(preview.payloadText.contains("20kg × 8次"))
        assertFalse(preview.payloadText.contains("95kg"))
        assertFalse(preview.payloadText.contains("睡眠质量: 3/5"))
        assertTrue(preview.payloadText.contains("有效视频"))
        assertEquals("v2_day_3", preview.visibleDays.first().id)
    }

    @Test
    fun validatorRejectsMalformedConflictingAndEmptyBlockProposals() = runTest {
        val days = planRepo.observeDays().first()
        val slot = days.first().blocks.first().slots.single()
        val change = """{"type":"UPDATE_SLOT","slotId":"${slot.id}","targetWeightKg":20}"""
        val invalid = listOf("{}", """{"explanation":"ok","operations":null}""",
            """{"explanation":"ok","operations":[$change,$change]}""",
            """{"explanation":"ok","operations":[{"type":"REMOVE_SLOT","slotId":"${slot.id}"}]}""",
            """{"explanation":"ok","operations":[{"type":"UPDATE_SLOT","slotId":"${slot.id}","distanceMeters":2}]}""")
        invalid.forEach { assertTrue(it, AiProposalValidator.parseAndValidate(it, days) is AiValidationResult.Invalid) }
        val valid = """{"explanation":"动作 {A}","operations":[]}"""
        listOf(valid, "```JSON\n$valid\n```").forEach {
            assertTrue(AiProposalValidator.parseAndValidate(it, days) is AiValidationResult.Valid)
        }
    }

    @Test
    fun timedReplacementUsesRequestedTargetAndDoesNotOverwriteLaterEdits() = runTest {
        val days = planRepo.observeDays().first()
        val slot = days.first().blocks.first().slots.single()
        val response = """{"explanation":"调整","operations":[{"type":"REPLACE_SLOT","slotId":"${slot.id}",
            "newExerciseName":"静态保持","metric":"ISOMETRIC_SEC","durationMin":47}]}"""
        val result = AiProposalValidator.parseAndValidate(response, days) as AiValidationResult.Valid
        assertTrue(result.diffs.single().after.contains("47秒"))
        val applier = AiPlanApplier(database)
        applier.applyProposal("保持", result.proposal, result.diffs, expectedDays = days).getOrThrow()
        val changed = database.workoutPlanDao().slot(slot.id)!!
        assertEquals(47, changed.targetDurationSecMin)
        assertNull(changed.cueText)
        assertTrue(applier.applyProposal("过期", result.proposal, result.diffs, expectedDays = days).isFailure)
        planRepo.updateSlotWeight(slot.id, 22.0)
        assertTrue(applier.revertLastRevision().isFailure)
        assertEquals(22.0, database.workoutPlanDao().slot(slot.id)!!.targetWeightKg!!, 0.01)
    }
}
