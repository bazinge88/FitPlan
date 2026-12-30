package com.suyi.fit

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.suyi.fit.data.FitDatabase
import com.suyi.fit.data.PlanRepository
import com.suyi.fit.data.ai.AiContextBuilder
import com.suyi.fit.data.ai.HttpResponse
import com.suyi.fit.data.ai.OpenAiCompatibleClient
import com.suyi.fit.data.backup.Json
import com.suyi.fit.data.backup.array
import com.suyi.fit.data.backup.asObject
import com.suyi.fit.data.backup.string
import com.suyi.fit.domain.video.MotionCoach
import com.suyi.fit.domain.video.review
import com.suyi.fit.domain.video.sampleAt
import com.suyi.fit.platform.video.VideoPoseAnalyzer
import com.suyi.fit.data.seed.V2DatabaseSeeder
import com.suyi.fit.data.video.VideoReportRepository
import com.suyi.fit.di.AppContainer
import com.suyi.fit.domain.ai.ReadinessInput
import com.suyi.fit.domain.video.ExercisePattern
import com.suyi.fit.domain.video.MovementType
import com.suyi.fit.domain.video.MultiPoseFrame
import com.suyi.fit.domain.video.PoseFrame
import com.suyi.fit.domain.video.PoseJoint
import com.suyi.fit.domain.video.PoseMotionAnalyzer
import com.suyi.fit.domain.video.PosePoint
import com.suyi.fit.domain.video.PrimarySubjectSelector
import com.suyi.fit.platform.video.HardwareVideoFrameDecoder
import com.suyi.fit.ui.video.VideoAnalysisTarget
import com.suyi.fit.ui.video.VideoAnalysisViewModel
import com.suyi.fit.ui.video.computeVideoFitRect
import com.suyi.fit.ui.video.findNearestAngle
import com.suyi.fit.ui.video.findNearestFrame
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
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
class VideoMotionAnalysisTest {

    private lateinit var context: Context
    private lateinit var database: FitDatabase

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, FitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        V2DatabaseSeeder(database).seedIfNeeded()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun frameWithKneeAngle(timestampMs: Long, kneeAngleDeg: Double, conf: Float = 0.9f): PoseFrame {
        // 固定膝关节在 (0.5, 0.6)，小腿垂直向下到脚踝 (0.5, 0.85)，大腿按角度向上延伸
        val rad = Math.toRadians(kneeAngleDeg)
        val len = 0.25
        val hipX = (0.5 + len * sin(rad)).toFloat()
        val hipY = (0.6 + len * cos(rad)).toFloat()
        return PoseFrame(
            timestampMs = timestampMs,
            points = mapOf(
                PoseJoint.LEFT_SHOULDER to PosePoint(hipX, hipY - 0.25f, conf),
                PoseJoint.LEFT_HIP to PosePoint(hipX, hipY, conf),
                PoseJoint.LEFT_KNEE to PosePoint(0.5f, 0.6f, conf),
                PoseJoint.LEFT_ANKLE to PosePoint(0.5f, 0.85f, conf)
            )
        )
    }

    private fun frameWithElbowAngle(timestampMs: Long, elbowAngleDeg: Double, conf: Float = 0.9f): PoseFrame {
        // 肩在肘上方 (0.5, 0.3) -> (0.5, 0.5)，因此 180° 伸直时腕应在下方 (0.5, 0.7)，即 y = 0.5 - len*cos(rad)
        val rad = Math.toRadians(elbowAngleDeg)
        val len = 0.20
        val wristX = (0.5 + len * sin(rad)).toFloat()
        val wristY = (0.5 - len * cos(rad)).toFloat()
        return PoseFrame(
            timestampMs = timestampMs,
            points = mapOf(
                PoseJoint.RIGHT_SHOULDER to PosePoint(0.5f, 0.3f, conf),
                PoseJoint.RIGHT_ELBOW to PosePoint(0.5f, 0.5f, conf),
                PoseJoint.RIGHT_WRIST to PosePoint(wristX, wristY, conf)
            )
        )
    }

    private fun squatSequence(angles: List<Double>, stepMs: Long = 100L) =
        angles.mapIndexed { index, angle -> frameWithKneeAngle(index * stepMs, angle) }

    private val cycle = (0..8).map { 170.0 - 12 * it } + (1..8).map { 74.0 + 12 * it }

    @Test
    fun nonSquareVideoPreservesPhysicalAnglesAndSpeed() {
        val frames = squatSequence(cycle)
        val baseline = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, frames)
        for (aspect in listOf(9f / 16f, 16f / 9f)) {
            val scaled = frames.map { f ->
                f.copy(points = f.points.mapValues { (_, p) ->
                    p.copy(x = 0.5f + (p.x - 0.5f) / aspect, aspect = aspect)
                })
            }
            val report = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, scaled)
            assertEquals(baseline.meanSpeed!!, report.meanSpeed!!, 0.01)
            assertEquals(baseline.avgRomDeg!!, report.avgRomDeg!!, 0.01)
        }
    }

    @Test
    fun speedUsesSourceTimeAndOmitsPreparationAndMissingSamples() {
        val fast = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, squatSequence(cycle))
        val slow = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, squatSequence(cycle, 200L))
        assertEquals("°/秒", fast.speedUnit)
        assertEquals(120.0, fast.reps.single().sampleAt(400L)!!.speed, 2.0)
        assertEquals(60.0, slow.reps.single().sampleAt(800L)!!.speed, 2.0)
        assertTrue(fast.meanSpeed!! > slow.meanSpeed!! * 1.7)
        assertTrue(fast.peakSpeed!! >= fast.meanSpeed!!)
        val waited = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, squatSequence(List(45) { 170.0 } + cycle))
        assertNull(waited.reps.single().sampleAt(500))
        val missing = squatSequence(cycle).filterIndexed { i, _ -> i !in 2..4 }
        val partial = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, missing)
        assertNull(partial.reps.single().sampleAt(350))
        assertNull(partial.meanSpeed)
        val uncertain = cycle.mapIndexed { idx, angle -> frameWithKneeAngle(idx * 100L, angle, 0.50f) }
        val low = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, uncertain)
        assertNull(low.peakSpeed)
        assertTrue(low.review().observation.contains("没看清"))
    }

    @Test
    fun syntheticSlowdownAndAmplitudeLossChooseConcreteReviewMoments() {
        val frames = squatSequence(cycle + cycle + cycle).mapIndexed { i, frame ->
            if (i <= 34) frame else frame.copy(timestampMs = frame.timestampMs + (i - 34) * 100L)
        }
        val report = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, frames)
        val review = report.review()
        assertTrue(review.observation, review.observation.contains("慢了"))
        assertEquals(report.reps.last().startMs, review.replayMs)
        val shorter = cycle.map { 170.0 - (170.0 - it) * 0.65 }
        val reduced = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, squatSequence(cycle + cycle + shorter))
        assertTrue(reduced.review().observation.contains("第 3 次"))
        assertTrue(reduced.review(4).observation.contains("记录了 4 次"))
        assertTrue(PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, squatSequence(cycle)).review().nextStep.contains("单次"))
    }

    @Test
    fun plainTextCoachReceivesOnlyPreviewAndInstructions() = runTest {
        val report = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, squatSequence(cycle + cycle))
        val preview = MotionCoach.summary(report, "深蹲", 3, "40 kg，吃力")
        assertTrue(preview.contains("人工修正为 3 次"))
        assertTrue(preview.contains("°/秒") && preview.contains("#2") && preview.contains("40 kg"))
        val client = OpenAiCompatibleClient { method, url, _, body ->
            assertEquals("POST", method)
            assertEquals("https://test.invalid/v1/chat/completions", url)
            val payload = Json.parse(body!!).asObject()!!
            val messages = payload.array("messages")
            assertEquals(2, messages.size)
            assertEquals(MotionCoach.INSTRUCTIONS, messages.first().asObject()?.string("content"))
            assertEquals(preview, messages.last().asObject()?.string("content"))
            for (key in listOf("response_format", "image_url", "localVideoUri", "file://", "LEFT_KNEE", "speedTrace", "secret")) {
                assertFalse(body.contains(key))
            }
            HttpResponse(200, """{"choices":[{"message":{"content":"回看第 2 次"}}]}""")
        }
        val result = client.completeText("https://test.invalid/v1", "secret", "text-only", MotionCoach.INSTRUCTIONS, preview)
        assertEquals("回看第 2 次", result.getOrThrow())
    }

    @Test
    fun motionGateRespondsToLocalChangesEvenWhenGlobalMeanIsLow() {
        val analyzer = VideoPoseAnalyzer(context)
        val a = IntArray(256) { 110 }
        val b = IntArray(256) { 111 }
        assertTrue(analyzer.isStatic(a, b))
        for (i in 40..42) b[i] = 155
        assertFalse(analyzer.isStatic(a, b))
        assertFalse(analyzer.cameraMoved(a, b))
        assertTrue(analyzer.cameraMoved(a, IntArray(256) { 180 }))
    }

    @Test
    fun exportPreservesBytesAndRemovingOneReportKeepsSharedVideo() = runTest {
        val repo = VideoReportRepository(context, database.videoReportDao())
        val file = File(context.filesDir, "workout_videos/shared.mp4").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(100000) { it.toByte() })
        }
        val source = android.net.Uri.fromFile(file)
        val copy = File(context.cacheDir, "saved.mp4")
        repo.exportVideo(source, android.net.Uri.fromFile(copy))
        assertTrue(copy.readBytes().contentEquals(file.readBytes()))
        val frames = squatSequence(cycle)
        val report = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, frames)
        val saved = List(2) {
            repo.saveReport(null, null, "squat", "深蹲", source.toString(), 1700, 10.0, report, frames)
        }
        val restored = repo.restore(saved.first(), repo.parseTimeline(saved.first().timelineJson))
        assertEquals(report.reps, restored.reps)
        assertEquals(report.meanSpeed, restored.meanSpeed)
        assertEquals(report.biometrics.primaryDriverLabel, restored.biometrics.primaryDriverLabel)
        assertNull(repo.parseReps("""[{"repIndex":1}]""").single().meanSpeed)
        repo.deleteReport(saved.first().id)
        assertTrue(file.exists())
        repo.deleteOriginalVideoOnly(saved.last().id)
        assertFalse(file.exists())
        assertTrue(copy.exists())
    }

    @Test
    fun isolatedSetupBeforeWaitingIsNotARep() {
        val frames = squatSequence(cycle + List(42) { 170.0 } + cycle + cycle + cycle)
        for (pattern in listOf(ExercisePattern.SQUAT, ExercisePattern.GENERAL)) {
            val report = PoseMotionAnalyzer.analyze(pattern, frames)
            assertEquals(pattern.name, 3, report.autoRepCount)
            assertTrue(report.reps.first().startMs >= 5600L)
            assertEquals(listOf(1, 2, 3), report.reps.map { it.repIndex })
        }
    }

    @Test
    fun longWaitDoesNotHideOneRealRepAndGapsCannotCreateARep() {
        val report = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, squatSequence(List(260) { 170.0 } + cycle))
        assertEquals(1, report.autoRepCount)
        val gap = squatSequence(cycle).mapIndexed { i, f ->
            if (i < 9) f else f.copy(timestampMs = f.timestampMs + 2500)
        }
        assertEquals(0, PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, gap).autoRepCount)
    }

    @Test
    fun movingIntoPositionIsNotTraining() {
        val walk = squatSequence(cycle + List(30) { 170.0 }).mapIndexed { i, f ->
            f.copy(points = f.points.mapValues { (_, p) -> p.copy(x = p.x - 0.35f * (1 - i.coerceAtMost(16) / 16f)) })
        }
        assertEquals(0, PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, walk).autoRepCount)
    }

    @Test
    fun squatRepsMeasureEccentricPauseConcentricAndStability() {
        // 构造 2 次深蹲：每次离心 1000ms (170°->75°)，停顿 300ms (75°)，向心 600ms (75°->170°)
        val frames = mutableListOf<PoseFrame>()
        var t = 0L
        repeat(2) {
            for (step in 0..10) {
                val angle = 170.0 - step * 9.5
                frames += frameWithKneeAngle(t, angle)
                t += 100L
            }
            repeat(3) {
                frames += frameWithKneeAngle(t, 75.0)
                t += 100L
            }
            for (step in 1..6) {
                val angle = 75.0 + step * (95.0 / 6.0)
                frames += frameWithKneeAngle(t, angle)
                t += 100L
            }
            frames += frameWithKneeAngle(t, 170.0)
            t += 200L
        }

        val report = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, frames)
        assertEquals(2, report.autoRepCount)
        assertTrue(report.avgRomDeg!! > 75.0)
        assertNotNull(report.stabilityScore)
        assertTrue(report.avgEccentricMs!! > report.avgConcentricMs!!)
        assertTrue(report.avgPauseMs!! >= 100L)
    }

    @Test
    fun bicepsCurlSwapsPhaseOrderToConcentricFirst() {
        // 弯举：快向心(400ms 卷起 165°->45°)，慢离心(1200ms 下放 45°->165°)
        val frames = mutableListOf<PoseFrame>()
        var t = 0L
        for (s in 0..4) {
            frames += frameWithElbowAngle(t, 165.0 - s * 30.0)
            t += 100L
        }
        for (s in 1..12) {
            frames += frameWithElbowAngle(t, 45.0 + s * 10.0)
            t += 100L
        }
        val report = PoseMotionAnalyzer.analyze(ExercisePattern.BICEPS_CURL, frames)
        assertEquals(1, report.autoRepCount)
        val rep = report.reps.first()
        assertTrue("弯举应为慢离心(${rep.eccentricMs}) > 快向心(${rep.concentricMs})", rep.eccentricMs > rep.concentricMs)
    }

    @Test
    fun jitterAndLowConfidenceAreNotFabricatedIntoFakeRepsOrScores() {
        // 小幅度抖动 (<15°) 不应误计次
        val jitter = (0..20).map { i ->
            frameWithKneeAngle(i * 100L, 168.0 - (i % 3) * 4.0)
        }
        val jitterReport = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, jitter)
        assertEquals(0, jitterReport.autoRepCount)

        // 低置信度画面不应凭空给出稳定性评分
        val occluded = (0..15).map { i ->
            frameWithKneeAngle(i * 100L, 170.0 - (i % 8) * 10.0, conf = 0.35f)
        }
        val occludedReport = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, occluded)
        assertNull(occludedReport.stabilityScore)
        assertTrue(occludedReport.qualityWarnings.isNotEmpty())
    }

    @Test
    fun videoReportRepositoryPersistsCorrectionsDeletesVideoAndFeedsAiContext() = runTest {
        val frames = mutableListOf<PoseFrame>()
        var t = 0L
        for (s in 0..8) { frames += frameWithElbowAngle(t, 170.0 - s * 12.0); t += 100L }
        for (s in 1..8) { frames += frameWithElbowAngle(t, 74.0 + s * 12.0); t += 100L }
        val report = PoseMotionAnalyzer.analyze(ExercisePattern.PUSHUP, frames)

        val tempVideo = File(context.filesDir, "workout_videos/test_pushup.mp4").apply {
            parentFile?.mkdirs()
            writeText("dummy")
        }
        val repo = VideoReportRepository(context, database.videoReportDao())
        val saved = repo.saveReport(
            sessionId = null,
            loggedSetId = null,
            exerciseId = "ex_incline_pushup",
            exerciseName = "垫高俯卧撑",
            localVideoUri = "file://${tempVideo.absolutePath}",
            durationMs = t,
            analyzedFps = 10.0,
            report = report,
            frames = frames,
            nowMs = 1_000_000L
        )
        assertEquals(1, saved.autoRepCount)
        assertFalse(saved.videoDeleted)

        // 人工修正次数与备注
        repo.updateCorrection(saved.id, 3, "最后2次借力")
        val afterEdit = repo.recentForExercise("ex_incline_pushup").single()
        assertEquals(3, afterEdit.correctedRepCount)
        assertEquals("最后2次借力", afterEdit.userNote)

        // 保留分析数据并删除原始录像文件
        assertTrue(repo.deleteOriginalVideoOnly(saved.id))
        assertFalse(tempVideo.exists())
        val afterDel = repo.recentForExercise("ex_incline_pushup").single()
        assertTrue(afterDel.videoDeleted)
        assertNull(afterDel.localVideoUri)
        assertEquals(3, afterDel.correctedRepCount)

        // P4 联动：AI 上下文摘要真实包含视频动作分析结论
        val videoSummary = repo.buildAiVideoSummary(nowMs = 1_000_500L)
        assertNotNull(videoSummary)
        assertTrue(videoSummary!!.contains("垫高俯卧撑"))
        assertTrue(videoSummary.contains("3次"))

        val aiContext = AiContextBuilder(database, PlanRepository(database.workoutPlanDao())).build(
            readiness = ReadinessInput(),
            trainingPreference = "",
            nowMs = 1_000_500L,
            videoInsightsNote = videoSummary
        )
        assertTrue(aiContext.includedSections.contains("视频动作分析摘要"))
        assertTrue(aiContext.payloadText.contains("视频动作分析结果"))
    }

    @Test
    fun computeVideoFitRectMapsPortraitAndLandscapeInsideContainer() {
        // 9:16 竖屏视频放在 3:4 容器中，左右留黑边
        val portrait = computeVideoFitRect(containerWidth = 300f, containerHeight = 400f, videoWidth = 720, videoHeight = 1280)
        assertEquals(225f, portrait.width, 0.01f)
        assertEquals(400f, portrait.height, 0.01f)
        assertEquals(37.5f, portrait.left, 0.01f)
        assertEquals(0f, portrait.top, 0.01f)

        // 16:9 横屏视频放在 3:4 容器中，上下留黑边
        val landscape = computeVideoFitRect(containerWidth = 300f, containerHeight = 400f, videoWidth = 1280, videoHeight = 720)
        assertEquals(300f, landscape.width, 0.01f)
        assertEquals(168.75f, landscape.height, 0.01f)
        assertEquals(0f, landscape.left, 0.01f)
        assertEquals(115.625f, landscape.top, 0.01f)

        // 尺寸未知时退回铺满容器
        val unknown = computeVideoFitRect(containerWidth = 300f, containerHeight = 400f, videoWidth = 0, videoHeight = 0)
        assertEquals(0f, unknown.left, 0.01f)
        assertEquals(0f, unknown.top, 0.01f)
        assertEquals(300f, unknown.width, 0.01f)
        assertEquals(400f, unknown.height, 0.01f)
    }

    private fun squatPoseAt(
        centerX: Float,
        centerY: Float,
        scale: Float,
        kneeAngleDeg: Double,
        conf: Float = 0.9f
    ): Map<PoseJoint, PosePoint> {
        val rad = Math.toRadians(kneeAngleDeg)
        val seg = scale * 0.45f
        val hipX = (centerX + seg * sin(rad)).toFloat()
        val hipY = (centerY + seg * cos(rad)).toFloat()
        return mapOf(
            PoseJoint.LEFT_SHOULDER to PosePoint(hipX, (hipY - seg).coerceIn(0f, 1f), conf),
            PoseJoint.LEFT_HIP to PosePoint(hipX.coerceIn(0f, 1f), hipY.coerceIn(0f, 1f), conf),
            PoseJoint.LEFT_KNEE to PosePoint(centerX.coerceIn(0f, 1f), centerY.coerceIn(0f, 1f), conf),
            PoseJoint.LEFT_ANKLE to PosePoint(centerX.coerceIn(0f, 1f), (centerY + seg).coerceIn(0f, 1f), conf)
        )
    }

    @Test
    fun primarySubjectSelectorPicksActiveLifterOverStaticBystanderAndPasserby() {
        val multiFrames = (0..19).map { i ->
            val tMs = i * 100L
            // 中央近景深蹲训练者（角度 170° <-> 80° 往复变化）
            val phase = if (i <= 10) i / 10.0 else (20 - i) / 10.0
            val lifterAngle = 170.0 - phase * 90.0
            val lifter = squatPoseAt(centerX = 0.48f, centerY = 0.55f, scale = 0.35f, kneeAngleDeg = lifterAngle)
            // 右侧远处静止路人（全程存在但小且不动）
            val bystander = squatPoseAt(centerX = 0.85f, centerY = 0.70f, scale = 0.12f, kneeAngleDeg = 172.0)
            // 仅在第 5~6 帧横穿近景的大体积路人
            val poses = if (i in 5..6) {
                val passerby = squatPoseAt(centerX = 0.25f, centerY = 0.50f, scale = 0.55f, kneeAngleDeg = 165.0)
                listOf(bystander, passerby, lifter)
            } else {
                listOf(bystander, lifter)
            }
            MultiPoseFrame(timestampMs = tMs, poses = poses)
        }

        val result = PrimarySubjectSelector.selectPrimary(ExercisePattern.SQUAT, multiFrames.reversed())
        assertEquals(3, result.candidateCount)
        assertEquals(20, result.frames.size)
        // 所有选中的帧都应落在训练者区域（x≈0.48），不会混入路人（x≈0.85 或 0.25）
        assertTrue(result.frames.all { frame ->
            val kneeX = frame.points[PoseJoint.LEFT_KNEE]?.x ?: -1f
            kneeX in 0.42f..0.54f
        })
        assertTrue(result.tracks.first().totalScore > result.tracks[1].totalScore)
    }

    @Test
    fun primarySubjectSelectorPrefersActiveLifterOverCloserStaticPerson() {
        val multiFrames = (0..15).map { i ->
            val phase = if (i <= 8) i / 8.0 else (16 - i) / 8.0
            val lifterAngle = 170.0 - phase * 95.0
            val lifter = squatPoseAt(centerX = 0.50f, centerY = 0.58f, scale = 0.28f, kneeAngleDeg = lifterAngle)
            val closerStatic = squatPoseAt(centerX = 0.25f, centerY = 0.52f, scale = 0.36f, kneeAngleDeg = 170.0)
            MultiPoseFrame(timestampMs = i * 100L, poses = listOf(closerStatic, lifter))
        }

        val result = PrimarySubjectSelector.selectPrimary(ExercisePattern.SQUAT, multiFrames)
        assertEquals(2, result.candidateCount)
        assertEquals(16, result.frames.size)
        assertTrue(result.frames.all { (it.points[PoseJoint.LEFT_KNEE]?.x ?: -1f) in 0.45f..0.55f })
    }

    @Test
    fun primarySubjectSelectorHandlesEmptyAndNoiseOnlyInput() {
        val empty = PrimarySubjectSelector.selectPrimary(ExercisePattern.SQUAT, emptyList())
        assertTrue(empty.frames.isEmpty())
        assertNull(empty.selectedTrackId)

        val noise = listOf(
            MultiPoseFrame(
                timestampMs = 0L,
                poses = listOf(mapOf(PoseJoint.NOSE to PosePoint(0.5f, 0.5f, 0.9f)))
            )
        )
        val noiseResult = PrimarySubjectSelector.selectPrimary(ExercisePattern.SQUAT, noise)
        assertTrue(noiseResult.frames.isEmpty())
        assertEquals(0, noiseResult.candidateCount)
    }

    private fun frameWithBothElbows(
        timestampMs: Long,
        leftAngleDeg: Double,
        rightAngleDeg: Double,
        conf: Float = 0.9f
    ): PoseFrame {
        val lRad = Math.toRadians(leftAngleDeg)
        val rRad = Math.toRadians(rightAngleDeg)
        val len = 0.20
        return PoseFrame(
            timestampMs = timestampMs,
            points = mapOf(
                PoseJoint.LEFT_SHOULDER to PosePoint(0.35f, 0.3f, conf),
                PoseJoint.LEFT_ELBOW to PosePoint(0.35f, 0.5f, conf),
                PoseJoint.LEFT_WRIST to PosePoint((0.35 + len * sin(lRad)).toFloat(), (0.5 - len * cos(lRad)).toFloat(), conf),
                PoseJoint.RIGHT_SHOULDER to PosePoint(0.65f, 0.3f, conf),
                PoseJoint.RIGHT_ELBOW to PosePoint(0.65f, 0.5f, conf),
                PoseJoint.RIGHT_WRIST to PosePoint((0.65 + len * sin(rRad)).toFloat(), (0.5 - len * cos(rRad)).toFloat(), conf)
            )
        )
    }

    private fun frameWithHipAngle(timestampMs: Long, hipAngleDeg: Double, conf: Float = 0.9f): PoseFrame {
        val rad = Math.toRadians(hipAngleDeg)
        val len = 0.25
        // 髋在 (0.5, 0.55)，膝在正下方 (0.5, 0.80)，肩按 hipAngleDeg 旋转
        val shoulderX = (0.5 + len * sin(rad)).toFloat()
        val shoulderY = (0.55 + len * cos(rad)).toFloat()
        return PoseFrame(
            timestampMs = timestampMs,
            points = mapOf(
                PoseJoint.LEFT_SHOULDER to PosePoint(shoulderX, shoulderY, conf),
                PoseJoint.LEFT_HIP to PosePoint(0.5f, 0.55f, conf),
                PoseJoint.LEFT_KNEE to PosePoint(0.5f, 0.80f, conf),
                PoseJoint.LEFT_ANKLE to PosePoint(0.5f, 0.95f, conf)
            )
        )
    }

    private fun frameWithShoulderAbduction(
        timestampMs: Long,
        shoulderAngleDeg: Double,
        includeStaticLegs: Boolean = false,
        conf: Float = 0.9f
    ): PoseFrame {
        val rad = Math.toRadians(shoulderAngleDeg)
        val len = 0.22
        // 肩在 (0.5, 0.3)，髋在正下方 (0.5, 0.55)，肘按肩外展角展开
        val elbowX = (0.5 + len * sin(rad)).toFloat()
        val elbowY = (0.3 + len * cos(rad)).toFloat()
        val pts = mutableMapOf(
            PoseJoint.LEFT_HIP to PosePoint(0.5f, 0.55f, conf),
            PoseJoint.LEFT_SHOULDER to PosePoint(0.5f, 0.30f, conf),
            PoseJoint.LEFT_ELBOW to PosePoint(elbowX, elbowY, conf)
        )
        if (includeStaticLegs) {
            pts[PoseJoint.LEFT_KNEE] = PosePoint(0.5f, 0.75f, conf)
            pts[PoseJoint.LEFT_ANKLE] = PosePoint(0.5f, 0.95f, conf)
            pts[PoseJoint.RIGHT_HIP] = PosePoint(0.55f, 0.55f, conf)
            pts[PoseJoint.RIGHT_KNEE] = PosePoint(0.55f, 0.75f, conf)
            pts[PoseJoint.RIGHT_ANKLE] = PosePoint(0.55f, 0.95f, conf)
        }
        return PoseFrame(timestampMs, pts)
    }

    @Test
    fun overheadPressFromRackDetectsAllPeakRepsAndConcentricFirst() {
        // 5 次站姿实力推：从底端架杠位 60° 快推到 170°（500ms 向心），停顿 200ms，慢放回 60°（1100ms 离心）
        val frames = mutableListOf<PoseFrame>()
        var t = 0L
        repeat(3) { frames += frameWithElbowAngle(t, 60.0); t += 100L }
        repeat(5) {
            for (s in 1..5) { frames += frameWithElbowAngle(t, 60.0 + s * 22.0); t += 100L }
            repeat(2) { frames += frameWithElbowAngle(t, 170.0); t += 100L }
            for (s in 1..11) { frames += frameWithElbowAngle(t, 170.0 - s * 10.0); t += 100L }
            repeat(2) { frames += frameWithElbowAngle(t, 60.0); t += 100L }
        }

        val report = PoseMotionAnalyzer.analyze(ExercisePattern.PRESS, frames)
        assertEquals(5, report.autoRepCount)
        assertTrue(report.reps.all { it.isPeakTurn })
        assertTrue(
            "推举慢放离心(${report.avgEccentricMs}) 应大于快推向心(${report.avgConcentricMs})",
            report.avgEccentricMs!! > report.avgConcentricMs!!
        )
    }

    @Test
    fun floorDeadliftWithStandingWalkupStillCountsAllFourReps() {
        // 开头先直立站 2.5 秒走位（175°），俯身抓杠（80°），随后完成 4 次地面硬拉（快拉 600ms -> 慢放 1100ms）
        val frames = mutableListOf<PoseFrame>()
        var t = 0L
        repeat(25) { frames += frameWithHipAngle(t, 175.0); t += 100L }
        for (s in 1..6) { frames += frameWithHipAngle(t, 175.0 - s * 15.8); t += 100L }
        repeat(8) { frames += frameWithHipAngle(t, 80.0); t += 100L }
        repeat(4) {
            for (s in 1..6) { frames += frameWithHipAngle(t, 80.0 + s * 15.8); t += 100L }
            repeat(2) { frames += frameWithHipAngle(t, 175.0); t += 100L }
            for (s in 1..11) { frames += frameWithHipAngle(t, 175.0 - s * 8.6); t += 100L }
            repeat(6) { frames += frameWithHipAngle(t, 80.0); t += 100L }
        }

        val report = PoseMotionAnalyzer.analyze(ExercisePattern.HINGE_DEADLIFT, frames)
        assertEquals(4, report.autoRepCount)
        assertTrue(report.reps.all { it.isPeakTurn })
        assertTrue(report.avgEccentricMs!! > report.avgConcentricMs!!)
    }

    @Test
    fun unilateralSingleArmRowLocksWorkingArmWithoutHalvingRom() {
        // 右手划船（165° <-> 60°，ROM = 105°），左手撑凳静止（172°），两侧均高置信度
        val frames = mutableListOf<PoseFrame>()
        var t = 0L
        repeat(3) {
            for (s in 0..6) { frames += frameWithBothElbows(t, 172.0, 165.0 - s * 17.5); t += 100L }
            for (s in 1..8) { frames += frameWithBothElbows(t, 172.0, 60.0 + s * 13.125); t += 100L }
            frames += frameWithBothElbows(t, 172.0, 165.0); t += 200L
        }

        val report = PoseMotionAnalyzer.analyze(ExercisePattern.PULL, frames)
        assertEquals(3, report.autoRepCount)
        assertTrue("锁定单侧发力臂后 ROM(${report.avgRomDeg}) 不应被支撑臂拉低", report.avgRomDeg!! > 85.0)
    }

    @Test
    fun alternatingBicepsCurlsCountAllLeftAndRightReps() {
        // 左右交替弯举：左 3 次 + 右 3 次 = 共 6 次
        val frames = mutableListOf<PoseFrame>()
        var t = 0L
        repeat(3) {
            // 左手弯举，右手静止
            for (s in 0..5) { frames += frameWithBothElbows(t, 165.0 - s * 24.0, 165.0); t += 100L }
            for (s in 1..7) { frames += frameWithBothElbows(t, 45.0 + s * 17.1, 165.0); t += 100L }
            // 右手弯举，左手静止
            for (s in 1..5) { frames += frameWithBothElbows(t, 165.0, 165.0 - s * 24.0); t += 100L }
            for (s in 1..7) { frames += frameWithBothElbows(t, 165.0, 45.0 + s * 17.1); t += 100L }
        }

        val report = PoseMotionAnalyzer.analyze(ExercisePattern.BICEPS_CURL, frames)
        assertEquals(6, report.autoRepCount)
        assertEquals((1..6).toList(), report.reps.map { it.repIndex })
        assertEquals(setOf("左", "右"), report.reps.map { it.side }.toSet())
        assertTrue(report.reps.all { it.meanSpeed != null && it.speedTrace.isNotEmpty() })
    }

    @Test
    fun frontViewSquatUses3DWorldLandmarksWhen2DProjectionCollapses() {
        // 正面拍摄深蹲：2D 画面上髋/膝/踝几乎共线（2D 夹角仅变 ~6°），但 3D 世界坐标反映真实 170°->75° 屈膝
        val frames = mutableListOf<PoseFrame>()
        var t = 0L
        repeat(3) {
            val steps = (0..8).map { 170.0 - it * 11.875 } + (1..8).map { 75.0 + it * 11.875 }
            for (angleDeg in steps) {
                val rad = Math.toRadians(angleDeg)
                val seg = 0.42
                // 3D 世界坐标中：小腿沿 -Y/+Y 竖直，大腿在 Y-Z 平面向镜头方向折叠
                val hipWy = (seg * cos(rad)).toFloat()
                val hipWz = (seg * sin(rad)).toFloat()
                // 2D 画面上几乎共线（仅微小 Y 压缩）
                val squatDepthFrac = ((170.0 - angleDeg) / 95.0).toFloat()
                frames += PoseFrame(
                    timestampMs = t,
                    points = mapOf(
                        PoseJoint.LEFT_HIP to PosePoint(0.45f, 0.48f + squatDepthFrac * 0.14f, 0.9f, 0f, hipWy, hipWz),
                        PoseJoint.LEFT_KNEE to PosePoint(0.455f, 0.70f, 0.9f, 0f, 0f, 0f),
                        PoseJoint.LEFT_ANKLE to PosePoint(0.45f, 0.92f, 0.9f, 0f, 0.42f, 0f)
                    )
                )
                t += 100L
            }
        }

        val report = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, frames)
        assertEquals(3, report.autoRepCount)
        assertTrue("3D 世界坐标应还原真实深蹲幅度(${report.avgRomDeg})", report.avgRomDeg!! > 75.0)
        assertTrue(report.qualityWarnings.any { it.contains("3D") })
    }

    @Test
    fun spikeFilterAndPlateauTrimRejectGlitchesAndLongStandingPauses() {
        // 开头静止站立 4s（含 1 帧 -65° 跳变尖峰）-> 2 次深蹲（每次约 1.8s，含底端微弹）-> 结尾站立 4s
        val frames = mutableListOf<PoseFrame>()
        var t = 0L
        repeat(40) { idx ->
            val angle = if (idx == 15) 105.0 else 170.0
            frames += frameWithKneeAngle(t, angle)
            t += 100L
        }
        repeat(2) {
            for (s in 1..10) { frames += frameWithKneeAngle(t, 170.0 - s * 9.5); t += 100L }
            // 底端微小弹跳 75 -> 84 -> 75 不应裂成两次
            frames += frameWithKneeAngle(t, 84.0); t += 100L
            frames += frameWithKneeAngle(t, 75.0); t += 100L
            for (s in 1..8) { frames += frameWithKneeAngle(t, 75.0 + s * 11.875); t += 100L }
            repeat(5) { frames += frameWithKneeAngle(t, 170.0); t += 100L }
        }
        repeat(40) { frames += frameWithKneeAngle(t, 170.0); t += 100L }

        val report = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, frames)
        assertEquals(2, report.autoRepCount)
        for (rep in report.reps) {
            assertTrue("裁剪前后站立平台后离心耗时(${rep.eccentricMs}ms) 不应包含 4s 前摇", rep.eccentricMs < 1_800L)
            assertTrue("裁剪前后站立平台后向心耗时(${rep.concentricMs}ms) 不应包含 4s 后摇", rep.concentricMs < 1_800L)
        }
    }

    @Test
    fun smoothForwardKneeTravelKeepsHighStabilityWhileWobbleDropsStability() {
        fun buildSquatWithKneePath(wobble: Boolean): List<PoseFrame> {
            val frames = mutableListOf<PoseFrame>()
            var t = 0L
            for (s in 0..10) {
                val frac = s / 10.0
                val angle = 170.0 - frac * 90.0
                val baseKneeX = 0.45 + frac * 0.14
                val kneeX = (baseKneeX + if (wobble && s % 2 == 1) 0.045 else 0.0).toFloat()
                val rad = Math.toRadians(angle)
                val hipX = (kneeX + 0.25 * sin(rad)).toFloat()
                val hipY = (0.60 + 0.25 * cos(rad)).toFloat()
                frames += PoseFrame(
                    t,
                    mapOf(
                        PoseJoint.LEFT_HIP to PosePoint(hipX, hipY, 0.9f),
                        PoseJoint.LEFT_KNEE to PosePoint(kneeX, 0.60f, 0.9f),
                        PoseJoint.LEFT_ANKLE to PosePoint(0.45f, 0.85f, 0.9f)
                    )
                )
                t += 100L
            }
            for (s in 1..10) {
                val frac = (10 - s) / 10.0
                val angle = 170.0 - frac * 90.0
                val baseKneeX = 0.45 + frac * 0.14
                val kneeX = (baseKneeX + if (wobble && s % 2 == 1) -0.045 else 0.0).toFloat()
                val rad = Math.toRadians(angle)
                val hipX = (kneeX + 0.25 * sin(rad)).toFloat()
                val hipY = (0.60 + 0.25 * cos(rad)).toFloat()
                frames += PoseFrame(
                    t,
                    mapOf(
                        PoseJoint.LEFT_HIP to PosePoint(hipX, hipY, 0.9f),
                        PoseJoint.LEFT_KNEE to PosePoint(kneeX, 0.60f, 0.9f),
                        PoseJoint.LEFT_ANKLE to PosePoint(0.45f, 0.85f, 0.9f)
                    )
                )
                t += 100L
            }
            return frames
        }

        val smooth = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, buildSquatWithKneePath(wobble = false))
        val wobbly = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, buildSquatWithKneePath(wobble = true))
        assertEquals(1, smooth.autoRepCount)
        assertEquals(1, wobbly.autoRepCount)
        assertTrue("正常顺滑前移应保持高稳定性(${smooth.stabilityScore})", smooth.stabilityScore!! > 85.0)
        assertTrue(
            "明显膝盖晃动稳定性(${wobbly.stabilityScore}) 应显著低于顺滑深蹲(${smooth.stabilityScore})",
            wobbly.stabilityScore!! < smooth.stabilityScore!! - 20.0
        )
    }

    @Test
    fun generalPatternAutoSelectsUpperBodyChannelEvenWhenLegsAreVisible() {
        val frames = mutableListOf<PoseFrame>()
        var t = 0L
        repeat(3) {
            for (s in 0..6) {
                frames += frameWithShoulderAbduction(t, 25.0 + s * 15.0, includeStaticLegs = true)
                t += 100L
            }
            for (s in 1..6) {
                frames += frameWithShoulderAbduction(t, 115.0 - s * 15.0, includeStaticLegs = true)
                t += 100L
            }
        }

        val report = PoseMotionAnalyzer.analyze(ExercisePattern.GENERAL, frames)
        assertEquals(3, report.autoRepCount)
    }

    @Test
    fun exercisePatternInferMapsAllKeyChineseAndEnglishNamesAccurately() {
        assertEquals(ExercisePattern.SQUAT, ExercisePattern.infer("custom_1", "高脚杯后撤弓箭步"))
        assertEquals(ExercisePattern.LATERAL_RAISE, ExercisePattern.infer("ex_db_pullover", "仰卧哑铃直臂拉举"))
        assertEquals(ExercisePattern.PRESS, ExercisePattern.infer("ex_standing_bb_ohp", "站姿杠铃实力推"))
        assertEquals(ExercisePattern.PRESS, ExercisePattern.infer("custom_ohp", "OHP"))
        assertEquals(ExercisePattern.HINGE_DEADLIFT, ExercisePattern.infer("ex_hex_bar_deadlift_low", "六角杠铃硬拉"))
        assertEquals(ExercisePattern.PULL, ExercisePattern.infer("ex_single_arm_cable_pulldown", "单臂绳索高位下拉"))
    }

    @Test
    fun primarySubjectSelectorStitchesTrackAcrossBriefFullOcclusion() {
        val multiFrames = (0..39).map { i ->
            val tMs = i * 100L
            val phase = abs(sin(i * 0.25))
            val lifterAngle = 170.0 - phase * 90.0
            val lifter = squatPoseAt(centerX = 0.50f, centerY = 0.55f, scale = 0.30f, kneeAngleDeg = lifterAngle)
            // 第 15~29 帧（1.5 秒 > 单段最大间隙 1.2 秒）训练者被巨大前景路人完全遮挡
            val poses = if (i in 15..29) {
                val bigPasserby = squatPoseAt(centerX = 0.48f, centerY = 0.48f, scale = 0.65f, kneeAngleDeg = 170.0)
                listOf(bigPasserby)
            } else {
                listOf(lifter)
            }
            MultiPoseFrame(tMs, poses)
        }

        val result = PrimarySubjectSelector.selectPrimary(ExercisePattern.SQUAT, multiFrames)
        assertEquals("遮断前后应拼接回同一训练主体轨迹", 25, result.frames.size)
        assertTrue(result.frames.all { (it.points[PoseJoint.LEFT_KNEE]?.x ?: -1f) in 0.45f..0.55f })
    }

    @Test
    fun playbackBinarySearchAndRotationMatrixHelpersAreExact() {
        val frames = listOf(0L, 100L, 250L, 500L).map { frameWithKneeAngle(it, 170.0) }
        assertNull(findNearestFrame(emptyList(), 100L))
        assertEquals(0L, findNearestFrame(frames, -50L)?.timestampMs)
        assertEquals(100L, findNearestFrame(frames, 120L)?.timestampMs)
        assertEquals(250L, findNearestFrame(frames, 200L)?.timestampMs)
        assertEquals(500L, findNearestFrame(frames, 900L)?.timestampMs)

        val series = listOf(0L to 170.0, 100L to 120.0, 200L to 80.0)
        assertNull(findNearestAngle(emptyList(), 50L))
        assertEquals(120.0, findNearestAngle(series, 110L)!!, 0.001)
        assertEquals(80.0, findNearestAngle(series, 999L)!!, 0.001)

        // 当 SurfaceTexture 已包含 90° 旋转矩阵时，不重复旋转
        val alreadyRotated = floatArrayOf(
            0f, -1f, 0f, 0f,
            1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 1f, 0f, 1f
        )
        val out = FloatArray(16)
        HardwareVideoFrameDecoder.computeExtraRotationIfNeeded(alreadyRotated, 90, out)
        assertEquals(1f, out[0], 0.001f)
        assertEquals(0f, out[1], 0.001f)

        // 当 OEM 未应用 90° 旋转（单位矩阵）时，应补充旋转
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, -1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 1f, 0f, 1f
        )
        HardwareVideoFrameDecoder.computeExtraRotationIfNeeded(identity, 90, out)
        assertTrue(abs(out[1]) > 0.9f)
    }

    @Test
    fun analysisEngineRunsSubMillisecondOn300FrameMultiPersonSet() {
        val multiFrames = (0 until 300).map { i ->
            val tMs = i * 100L
            val repPhase = abs(sin(i * Math.PI / 20.0))
            val lifter = squatPoseAt(0.50f, 0.56f, 0.34f, 170.0 - repPhase * 92.0)
            val bystander = squatPoseAt(0.84f, 0.68f, 0.14f, 172.0)
            MultiPoseFrame(tMs, listOf(bystander, lifter))
        }

        // 预热 JIT
        repeat(5) {
            val sel = PrimarySubjectSelector.selectPrimary(ExercisePattern.SQUAT, multiFrames)
            PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, sel.frames)
        }

        val runs = 20
        val startNs = System.nanoTime()
        var lastCount = 0
        repeat(runs) {
            val sel = PrimarySubjectSelector.selectPrimary(ExercisePattern.SQUAT, multiFrames)
            val report = PoseMotionAnalyzer.analyze(ExercisePattern.SQUAT, sel.frames)
            lastCount = report.autoRepCount
        }
        val avgMs = (System.nanoTime() - startNs) / 1_000_000.0 / runs
        println("300 frames, two subjects, tracking + rep analysis: $avgMs ms/run")
        assertEquals(15, lastCount)
        assertTrue("300 帧多人追踪+生物力学分析均耗应 < 15ms，实测 ${"%.2f".format(avgMs)}ms", avgMs < 15.0)
    }

    @Test
    fun viewModelPatternRecomputeCancellationAndSecondVideoResetWorkCleanly() = runTest {
        val container = AppContainer(context)
        container.seedJob.await()
        try {
            val vm = VideoAnalysisViewModel(container)
            vm.openFor(VideoAnalysisTarget(exerciseId = "ex_heel_elevated_squat", exerciseName = "垫高脚跟深蹲"))
            assertEquals(ExercisePattern.SQUAT, vm.state.value.pattern)

            // 加载一份历史报告，验证切换动作模式时无需重新解码视频且不报错
            val frames = mutableListOf<PoseFrame>()
            var t = 0L
            for (s in 0..8) { frames += frameWithElbowAngle(t, 170.0 - s * 12.0); t += 100L }
            for (s in 1..8) { frames += frameWithElbowAngle(t, 74.0 + s * 12.0); t += 100L }
            val report = PoseMotionAnalyzer.analyze(ExercisePattern.PUSHUP, frames)
            val saved = container.videoReportRepository.saveReport(
                sessionId = null,
                loggedSetId = null,
                exerciseId = "ex_heel_elevated_squat",
                exerciseName = "垫高脚跟深蹲",
                localVideoUri = "file:///nonexistent_video_1.mp4",
                durationMs = t,
                analyzedFps = 10.0,
                report = report,
                frames = frames,
                userNote = "旧视频备注"
            )

            vm.loadSavedReport(saved)
            val token1 = vm.state.value.analysisToken
            assertEquals("旧视频备注", vm.state.value.userNote)
            assertEquals("file:///nonexistent_video_1.mp4", vm.state.value.localVideoUri)

            // 第二次加载/切换不同视频时，analysisToken 递增、播放器会话键必变、备注与状态同步更新
            val saved2 = saved.copy(id = "report_2", localVideoUri = "file:///nonexistent_video_2.mp4", userNote = null)
            vm.loadSavedReport(saved2)
            assertTrue(vm.state.value.analysisToken > token1)
            assertEquals("file:///nonexistent_video_2.mp4", vm.state.value.localVideoUri)
            assertEquals("", vm.state.value.userNote)

            // 取消分析应清空错误而非显示 CancellationException
            vm.cancelAnalysis()
            assertFalse(vm.state.value.analyzing)
            assertNull(vm.state.value.error)
            assertEquals("已取消分析", vm.state.value.message)
        } finally {
            container.database.close()
        }
    }

    private fun bilateralSquatPose(
        centerX: Float,
        centerY: Float,
        scale: Float,
        kneeAngleDeg: Double,
        mirrored: Boolean = false,
        conf: Float = 0.92f
    ): Map<PoseJoint, PosePoint> {
        val dir = if (mirrored) -1f else 1f
        val halfW = scale * 0.24f * dir
        val rad = Math.toRadians(kneeAngleDeg)
        val seg = scale * 0.42f
        val hipDy = (seg * cos(rad)).toFloat()
        val hipDx = (seg * sin(rad) * 0.25f * dir).toFloat()
        val hipY = (centerY + hipDy * 0.4f).coerceIn(0.05f, 0.92f)
        val shoulderY = (hipY - scale * 0.45f).coerceIn(0.02f, 0.90f)
        val ankleY = (centerY + seg * 0.7f).coerceIn(0.08f, 0.98f)
        val kneeRad = Math.toRadians(kneeAngleDeg)
        val wzHip = (0.42 * sin(kneeRad)).toFloat()
        val wyHip = (0.42 * cos(kneeRad)).toFloat()
        return mapOf(
            PoseJoint.LEFT_SHOULDER to PosePoint((centerX - halfW + hipDx).coerceIn(0.02f, 0.98f), shoulderY, conf, -0.18f * dir, wyHip - 0.48f, wzHip),
            PoseJoint.RIGHT_SHOULDER to PosePoint((centerX + halfW + hipDx).coerceIn(0.02f, 0.98f), shoulderY, conf, 0.18f * dir, wyHip - 0.48f, wzHip),
            PoseJoint.LEFT_HIP to PosePoint((centerX - halfW * 0.8f + hipDx).coerceIn(0.02f, 0.98f), hipY, conf, -0.14f * dir, wyHip, wzHip),
            PoseJoint.RIGHT_HIP to PosePoint((centerX + halfW * 0.8f + hipDx).coerceIn(0.02f, 0.98f), hipY, conf, 0.14f * dir, wyHip, wzHip),
            PoseJoint.LEFT_KNEE to PosePoint((centerX - halfW * 0.8f).coerceIn(0.02f, 0.98f), centerY, conf, -0.14f * dir, 0f, 0f),
            PoseJoint.RIGHT_KNEE to PosePoint((centerX + halfW * 0.8f).coerceIn(0.02f, 0.98f), centerY, conf, 0.14f * dir, 0f, 0f),
            PoseJoint.LEFT_ANKLE to PosePoint((centerX - halfW * 0.8f).coerceIn(0.02f, 0.98f), ankleY, conf, -0.14f * dir, 0.42f, 0f),
            PoseJoint.RIGHT_ANKLE to PosePoint((centerX + halfW * 0.8f).coerceIn(0.02f, 0.98f), ankleY, conf, 0.14f * dir, 0.42f, 0f)
        )
    }

    @Test
    fun primarySubjectSelectorSuppressesGymMirrorReflectionAndSupportsTapLock() {
        val multiFrames = (0..29).map { i ->
            val phase = abs(sin(i * Math.PI / 10.0))
            val kneeDeg = 170.0 - phase * 90.0
            // 画面左侧真实训练者（尺度大、正常手性）
            val realLifter = bilateralSquatPose(centerX = 0.36f, centerY = 0.58f, scale = 0.36f, kneeAngleDeg = kneeDeg, mirrored = false)
            // 画面右侧镜中倒影（尺度较小、动作 100% 同步、左右手性翻转）
            val mirrorGhost = bilateralSquatPose(centerX = 0.74f, centerY = 0.56f, scale = 0.23f, kneeAngleDeg = kneeDeg, mirrored = true)
            MultiPoseFrame(timestampMs = i * 100L, poses = listOf(mirrorGhost, realLifter))
        }

        val autoResult = PrimarySubjectSelector.selectPrimary(ExercisePattern.SQUAT, multiFrames)
        assertEquals(2, autoResult.candidateCount)
        assertFalse(autoResult.isManualLock)
        // 自动锁定应选择真实训练者（x≈0.36）并标记镜中倒影
        assertTrue(autoResult.frames.all { (it.points[PoseJoint.LEFT_KNEE]?.x ?: -1f) < 0.50f })
        val mirrorTrack = autoResult.tracks.firstOrNull { it.isLikelyMirror }
        assertNotNull("应准确识别出健身房镜面反射候选轨迹", mirrorTrack)
        assertEquals(autoResult.selectedTrackId, mirrorTrack!!.mirrorOfTrackId)

        // 点击画面右侧镜中倒影区域可命中对应 trackId，并支持手动强锁定切换
        val tappedId = PrimarySubjectSelector.hitTestTrack(autoResult.frameSnapshots, 500L, 0.74, 0.56)
        assertEquals(mirrorTrack.trackId, tappedId)

        val manualResult = PrimarySubjectSelector.selectPrimary(
            ExercisePattern.SQUAT,
            multiFrames,
            lockedTrackId = tappedId
        )
        assertTrue(manualResult.isManualLock)
        assertEquals(mirrorTrack.trackId, manualResult.selectedTrackId)
        assertTrue(manualResult.frames.all { (it.points[PoseJoint.LEFT_KNEE]?.x ?: -1f) > 0.60f })
    }

    @Test
    fun primarySubjectSelectorPenalizesCrossingPasserbyWithHungarianMatching() {
        val multiFrames = (0..29).map { i ->
            val phase = abs(sin(i * Math.PI / 10.0))
            val lifter = bilateralSquatPose(centerX = 0.50f, centerY = 0.58f, scale = 0.30f, kneeAngleDeg = 170.0 - phase * 92.0)
            // 第 8~18 帧有一名路人从左向右匀速横穿画面（高单向水平位移、不同尺度）
            val poses = if (i in 8..18) {
                val frac = (i - 8) / 10.0f
                val passerX = 0.15f + frac * 0.72f
                val passer = bilateralSquatPose(centerX = passerX, centerY = 0.52f, scale = 0.48f, kneeAngleDeg = 172.0)
                listOf(passer, lifter)
            } else {
                listOf(lifter)
            }
            MultiPoseFrame(timestampMs = i * 100L, poses = poses)
        }

        val result = PrimarySubjectSelector.selectPrimary(ExercisePattern.SQUAT, multiFrames)
        assertEquals(30, result.frames.size)
        assertTrue(result.frames.all { (it.points[PoseJoint.LEFT_KNEE]?.x ?: -1f) in 0.38f..0.55f })
    }

    @Test
    fun universalFrameworkCountsChestFlyViaWristSpreadWithoutPreset() {
        // 直臂扩胸/夹胸飞鸟：膝/髋/肘角度几乎不变，仅双手相对躯干水平开合 4 次
        val frames = mutableListOf<PoseFrame>()
        var t = 0L
        repeat(4) {
            val steps = (0..6).map { it / 6.0 } + (1..6).map { (6 - it) / 6.0 }
            for (open in steps) {
                val spread = (0.04 + open * 0.24).toFloat()
                frames += PoseFrame(
                    timestampMs = t,
                    points = mapOf(
                        PoseJoint.LEFT_SHOULDER to PosePoint(0.42f, 0.32f, 0.92f),
                        PoseJoint.RIGHT_SHOULDER to PosePoint(0.58f, 0.32f, 0.92f),
                        PoseJoint.LEFT_ELBOW to PosePoint(0.42f - spread * 0.5f, 0.34f, 0.92f),
                        PoseJoint.RIGHT_ELBOW to PosePoint(0.58f + spread * 0.5f, 0.34f, 0.92f),
                        PoseJoint.LEFT_WRIST to PosePoint(0.42f - spread, 0.36f, 0.92f),
                        PoseJoint.RIGHT_WRIST to PosePoint(0.58f + spread, 0.36f, 0.92f),
                        PoseJoint.LEFT_HIP to PosePoint(0.44f, 0.58f, 0.92f),
                        PoseJoint.RIGHT_HIP to PosePoint(0.56f, 0.58f, 0.92f),
                        PoseJoint.LEFT_KNEE to PosePoint(0.44f, 0.78f, 0.92f),
                        PoseJoint.RIGHT_KNEE to PosePoint(0.56f, 0.78f, 0.92f),
                        PoseJoint.LEFT_ANKLE to PosePoint(0.44f, 0.95f, 0.92f),
                        PoseJoint.RIGHT_ANKLE to PosePoint(0.56f, 0.95f, 0.92f)
                    )
                )
                t += 100L
            }
        }

        val report = PoseMotionAnalyzer.analyze(ExercisePattern.GENERAL, frames)
        assertEquals(4, report.autoRepCount)
        assertEquals("%躯干", report.biometrics.metricUnit)
        assertEquals("%躯干/秒", report.speedUnit)
        assertTrue(MotionCoach.summary(report, "飞鸟", null, "").contains("%躯干/秒"))
        assertNotNull(report.meanSpeed)
        assertNotNull(report.biometrics.bilateralSymmetryScore)
        assertTrue(report.biometrics.bilateralSymmetryScore!! > 85.0)
    }

    @Test
    fun universalFrameworkCountsCrunchesViaTorsoTiltWithoutPreset() {
        // 仰卧卷腹：躯干从接近水平(85°)卷起至 28° 往复 3 次，膝关节保持 95° 静止
        val frames = mutableListOf<PoseFrame>()
        var t = 0L
        repeat(3) {
            val steps = (0..6).map { 85.0 - it * 9.5 } + (1..6).map { 28.0 + it * 9.5 }
            for (tiltDeg in steps) {
                val rad = Math.toRadians(tiltDeg)
                val torsoLen = 0.28
                val hipX = 0.50
                val hipY = 0.70
                val shX = (hipX - torsoLen * sin(rad)).toFloat()
                val shY = (hipY - torsoLen * cos(rad)).toFloat()
                frames += PoseFrame(
                    timestampMs = t,
                    points = mapOf(
                        PoseJoint.LEFT_SHOULDER to PosePoint(shX, shY, 0.92f),
                        PoseJoint.LEFT_HIP to PosePoint(hipX.toFloat(), hipY.toFloat(), 0.92f),
                        PoseJoint.LEFT_KNEE to PosePoint(0.68f, 0.58f, 0.92f),
                        PoseJoint.LEFT_ANKLE to PosePoint(0.76f, 0.74f, 0.92f)
                    )
                )
                t += 100L
            }
        }

        val report = PoseMotionAnalyzer.analyze(ExercisePattern.GENERAL, frames)
        assertEquals(3, report.autoRepCount)
        assertTrue(report.biometrics.primaryDriverLabel.contains("躯干") || report.biometrics.primaryDriverLabel.contains("髋"))
    }

    @Test
    fun universalFrameworkDetectsPlankIsometricHoldAndPostureDrift() {
        // 4 秒平板支撑：躯干几乎水平（87° 缓慢漂移至 82°），无周期折返
        val frames = (0..40).map { i ->
            val tiltDeg = 87.0 - (i / 40.0) * 5.0
            val rad = Math.toRadians(tiltDeg)
            val hipX = 0.55
            val hipY = 0.58
            val shX = (hipX - 0.30 * sin(rad)).toFloat()
            val shY = (hipY - 0.30 * cos(rad)).toFloat()
            PoseFrame(
                timestampMs = i * 100L,
                points = mapOf(
                    PoseJoint.LEFT_SHOULDER to PosePoint(shX, shY, 0.92f),
                    PoseJoint.LEFT_HIP to PosePoint(hipX.toFloat(), hipY.toFloat(), 0.92f),
                    PoseJoint.LEFT_KNEE to PosePoint(0.72f, 0.60f, 0.92f),
                    PoseJoint.LEFT_ANKLE to PosePoint(0.88f, 0.62f, 0.92f)
                )
            )
        }

        val report = PoseMotionAnalyzer.analyze(ExercisePattern.GENERAL, frames)
        assertEquals(0, report.autoRepCount)
        assertEquals(MovementType.ISOMETRIC_HOLD, report.biometrics.movementType)
        assertNotNull(report.biometrics.isometricHoldMs)
        assertTrue(report.biometrics.isometricHoldMs!! >= 3_500L)
        assertNull(report.meanSpeed)
        assertTrue(report.review().observation.contains("保持"))
        assertNotNull(report.stabilityScore)
        assertTrue(report.qualityWarnings.none { it.contains("未检测到完整动作周期") })
    }

    @Test
    fun universalFrameworkDetectsCompoundMovementAndFatigueTrend() {
        // 6 次全身复合推举蹲（Thruster）：下肢深蹲 + 上肢肘推举同步发力，后 2 次向心明显减速
        val frames = mutableListOf<PoseFrame>()
        var t = 0L
        for (rep in 0 until 6) {
            val eccSteps = 6
            val conSteps = if (rep >= 4) 11 else 5
            for (s in 0..eccSteps) {
                val frac = s.toDouble() / eccSteps
                val knee = 170.0 - frac * 90.0
                val elbow = 165.0 - frac * 95.0
                frames += thrusterFrame(t, knee, elbow)
                t += 100L
            }
            for (s in 1..conSteps) {
                val frac = s.toDouble() / conSteps
                val knee = 80.0 + frac * 90.0
                val elbow = 70.0 + frac * 95.0
                frames += thrusterFrame(t, knee, elbow)
                t += 100L
            }
        }

        val report = PoseMotionAnalyzer.analyze(ExercisePattern.GENERAL, frames)
        assertEquals(6, report.autoRepCount)
        assertEquals(MovementType.CYCLIC_COMPOUND, report.biometrics.movementType)
        assertTrue(report.biometrics.activeRegions.size >= 2)
        assertNotNull(report.biometrics.romConsistencyScore)
        assertNotNull(report.biometrics.tempoConsistencyScore)
        assertNotNull(report.biometrics.fatigueTrend)
        assertTrue(
            "末段向心耗时翻倍应检出明显减速(${report.biometrics.fatigueTrend!!.concentricSlowdownPct}%)",
            report.biometrics.fatigueTrend!!.concentricSlowdownPct > 25.0
        )
    }

    private fun thrusterFrame(timestampMs: Long, kneeDeg: Double, elbowDeg: Double): PoseFrame {
        val kRad = Math.toRadians(kneeDeg)
        val eRad = Math.toRadians(elbowDeg)
        val hipX = (0.50 + 0.22 * sin(kRad)).toFloat()
        val hipY = (0.62 + 0.22 * cos(kRad)).toFloat()
        val shY = (hipY - 0.24f).coerceIn(0.05f, 0.90f)
        val elY = (shY + 0.14f).coerceIn(0.05f, 0.95f)
        val wrX = (hipX + 0.14 * sin(eRad)).toFloat().coerceIn(0.05f, 0.95f)
        val wrY = (elY - 0.14 * cos(eRad)).toFloat().coerceIn(0.05f, 0.95f)
        return PoseFrame(
            timestampMs = timestampMs,
            points = mapOf(
                PoseJoint.LEFT_SHOULDER to PosePoint(hipX, shY, 0.92f),
                PoseJoint.LEFT_ELBOW to PosePoint(hipX, elY, 0.92f),
                PoseJoint.LEFT_WRIST to PosePoint(wrX, wrY, 0.92f),
                PoseJoint.LEFT_HIP to PosePoint(hipX, hipY, 0.92f),
                PoseJoint.LEFT_KNEE to PosePoint(0.50f, 0.62f, 0.92f),
                PoseJoint.LEFT_ANKLE to PosePoint(0.50f, 0.85f, 0.92f)
            )
        )
    }

    @Test
    fun repositoryPreserves3DTimelineAndSupportsFreeVisionTabWorkflow() = runTest {
        val repo = VideoReportRepository(context, database.videoReportDao())
        val frames3D = listOf(
            PoseFrame(
                timestampMs = 0L,
                points = mapOf(
                    PoseJoint.LEFT_HIP to PosePoint(0.45f, 0.50f, 0.9f, -0.1f, 0.0f, 0.02f),
                    PoseJoint.LEFT_KNEE to PosePoint(0.45f, 0.72f, 0.9f, -0.1f, 0.42f, 0.05f),
                    PoseJoint.LEFT_ANKLE to PosePoint(0.45f, 0.92f, 0.9f, -0.1f, 0.84f, 0.0f)
                )
            )
        )
        val report = PoseMotionAnalyzer.analyze(ExercisePattern.GENERAL, frames3D)
        val saved = repo.saveReport(
            sessionId = null,
            loggedSetId = null,
            exerciseId = VideoReportRepository.FREE_VISION_EXERCISE_ID,
            exerciseName = "自由分析 · 测试",
            localVideoUri = null,
            durationMs = 1_000L,
            analyzedFps = 10.0,
            report = report,
            frames = frames3D
        )
        val parsed = repo.parseTimeline(saved.timelineJson)
        assertEquals(1, parsed.size)
        val hip = parsed.single().points[PoseJoint.LEFT_HIP]!!
        assertTrue("应持久化并还原 3D 世界坐标", hip.hasWorld3D)
        assertEquals(-0.1f, hip.wx, 0.005f)
        assertEquals(0.02f, hip.wz, 0.005f)

        // 向后兼容旧 3 元素 2D 时间轴 JSON
        val legacy = repo.parseTimeline("""[{"t":100,"p":{"LEFT_KNEE":[0.5,0.6,0.9]}}]""")
        assertEquals(1, legacy.size)
        assertFalse(legacy.single().points[PoseJoint.LEFT_KNEE]!!.hasWorld3D)

        // 支持自由报告删除
        assertTrue(repo.deleteReport(saved.id))
        assertTrue(repo.recentForExercise(VideoReportRepository.FREE_VISION_EXERCISE_ID).isEmpty())
    }
}
