package com.suyi.fit.data.video

import android.content.Context
import android.net.Uri
import com.suyi.fit.data.backup.Json
import com.suyi.fit.data.backup.JsonValue
import com.suyi.fit.data.backup.asArray
import com.suyi.fit.data.backup.asLongOrNull
import com.suyi.fit.data.backup.asDoubleOrNull
import com.suyi.fit.domain.video.MotionSample
import com.suyi.fit.domain.video.phaseNames
import com.suyi.fit.domain.video.MovementType
import com.suyi.fit.domain.video.PoseMotionAnalyzer
import com.suyi.fit.domain.video.KinematicExtractor
import com.suyi.fit.domain.video.UniversalBiometrics
import com.suyi.fit.data.backup.array
import com.suyi.fit.data.backup.asObject
import com.suyi.fit.data.backup.asStringOrNull
import com.suyi.fit.data.backup.bool
import com.suyi.fit.data.backup.double
import com.suyi.fit.data.backup.int
import com.suyi.fit.data.backup.long
import com.suyi.fit.data.backup.obj
import com.suyi.fit.data.backup.string
import com.suyi.fit.data.dao.VideoReportDao
import com.suyi.fit.data.entity.SetVideoReportEntity
import com.suyi.fit.domain.video.ExercisePattern
import com.suyi.fit.domain.video.MotionAnalysisReport
import com.suyi.fit.domain.video.PoseFrame
import com.suyi.fit.domain.video.PoseJoint
import com.suyi.fit.domain.video.PosePoint
import com.suyi.fit.domain.video.RepMotionDetail
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * 视频动作分析报告仓库：
 * - 支持独立视觉 Tab 全量报告库与按动作筛选对比（复用 v6 表结构，零迁移风险）；
 * - 保存、人工修正次数/备注、删除单条报告或仅删除原始录像释放存储；
 * - 序列化时间轴时向后兼容地保留 3D 世界坐标，支持历史报告离线重算通用生物力学指标；
 * - 生成供 AI 教练联动的精简结构化摘要（P4）。
 */
class VideoReportRepository(
    private val context: Context,
    private val dao: VideoReportDao
) {

    suspend fun exportVideo(source: Uri, destination: Uri?) =
        exportOriginal(context.contentResolver, source, destination)

    fun observeAll(limit: Int = 100): Flow<List<SetVideoReportEntity>> =
        dao.observeAll(limit)

    fun observeForExercise(exerciseId: String): Flow<List<SetVideoReportEntity>> =
        dao.observeForExercise(exerciseId)

    suspend fun recentForExercise(exerciseId: String, limit: Int = 10): List<SetVideoReportEntity> =
        dao.recentForExercise(exerciseId, limit)

    suspend fun saveReport(
        sessionId: String?,
        loggedSetId: String?,
        exerciseId: String,
        exerciseName: String,
        localVideoUri: String?,
        durationMs: Long,
        analyzedFps: Double,
        report: MotionAnalysisReport,
        frames: List<PoseFrame>,
        correctedRepCount: Int? = null,
        userNote: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): SetVideoReportEntity = withContext(Dispatchers.IO) {
        val entity = SetVideoReportEntity(
            id = UUID.randomUUID().toString(),
            sessionId = sessionId,
            loggedSetId = loggedSetId,
            exerciseId = exerciseId,
            exerciseName = exerciseName,
            exercisePattern = report.pattern.name,
            localVideoUri = localVideoUri,
            videoDeleted = localVideoUri == null,
            durationMs = durationMs,
            analyzedFps = analyzedFps,
            autoRepCount = report.autoRepCount,
            correctedRepCount = correctedRepCount,
            avgConfidence = report.avgConfidence,
            avgEccentricMs = report.avgEccentricMs,
            avgPauseMs = report.avgPauseMs,
            avgConcentricMs = report.avgConcentricMs,
            avgRomDeg = report.avgRomDeg,
            stabilityScore = report.stabilityScore,
            repsJson = serializeReps(report),
            timelineJson = serializeTimeline(frames),
            warningsJson = Json.write(Json.arr(report.qualityWarnings.map { Json.str(it) })),
            userNote = userNote?.trim()?.take(200)?.ifBlank { null },
            createdAt = nowMs
        )
        dao.insert(entity)
        entity
    }

    suspend fun updateCorrection(reportId: String, correctedRepCount: Int?, userNote: String?) =
        withContext(Dispatchers.IO) {
            val existing = dao.byId(reportId) ?: return@withContext
            dao.update(
                existing.copy(
                    correctedRepCount = correctedRepCount?.coerceIn(0, 999),
                    userNote = userNote?.trim()?.take(200)?.ifBlank { null }
                )
            )
        }

    /** 保留分析报告与关键点摘要，删除本地原始录像释放手机存储。 */
    suspend fun deleteOriginalVideoOnly(reportId: String): Boolean = withContext(Dispatchers.IO) {
        val existing = dao.byId(reportId) ?: return@withContext false
        deleteOwnedVideoFile(existing)
        dao.update(existing.copy(localVideoUri = null, videoDeleted = true))
        true
    }

    /** 删除单条分析报告，并清理应用私有目录内对应的录像文件。 */
    suspend fun deleteReport(reportId: String): Boolean = withContext(Dispatchers.IO) {
        val existing = dao.byId(reportId) ?: return@withContext false
        deleteOwnedVideoFile(existing)
        dao.delete(reportId)
        true
    }

    private suspend fun deleteOwnedVideoFile(report: SetVideoReportEntity) {
        val source = report.localVideoUri ?: return
        val uri = Uri.parse(source)
        if (uri.scheme != "file" || dao.otherReferences(source, report.id) > 0) return
        runCatching {
            val file = File(uri.path ?: return).canonicalFile
            if (file.parentFile == File(context.filesDir, "workout_videos").canonicalFile) file.delete()
        }
    }

    suspend fun buildAiVideoSummary(nowMs: Long = System.currentTimeMillis()): String? =
        withContext(Dispatchers.IO) {
            val cutoff = nowMs - 30L * 86_400_000L
            val reports = dao.recentForCoach(cutoff, nowMs)
            if (reports.isEmpty()) return@withContext null
            buildString {
                for (r in reports) {
                    val effectiveReps = r.correctedRepCount ?: r.autoRepCount
                    val ecc = r.avgEccentricMs?.let { String.format(java.util.Locale.US, "%.1fs", it / 1000.0) } ?: "-"
                    val con = r.avgConcentricMs?.let { String.format(java.util.Locale.US, "%.1fs", it / 1000.0) } ?: "-"
                    val pause = r.avgPauseMs?.let { "${it}ms" } ?: "-"
                    val meta = Json.parse(r.repsJson).asObject()
                    val general = r.exercisePattern == ExercisePattern.GENERAL.name
                    val unit = meta?.string("unit") ?: if (general) "（旧记录单位未知）" else "°"
                    val rom = r.avgRomDeg?.let { "${it.roundToInt()}$unit" } ?: "-"
                    val speed = meta?.double("meanSpeed")?.let { "，整次均速${it.roundToInt()}$unit/秒" }.orEmpty()
                    val stab = r.stabilityScore?.let { "稳定性${it.roundToInt()}%" } ?: "稳定性未评估"
                    val conf = "${(r.avgConfidence * 100).roundToInt()}%"
                    val patternLabel = runCatching { ExercisePattern.valueOf(r.exercisePattern) }
                        .getOrDefault(ExercisePattern.GENERAL).label
                    append("- ${r.exerciseName}($patternLabel): ")
                    val phases = if (general) "前半程$ecc/停顿$pause/后半程$con" else "离心$ecc/停顿$pause/向心$con"
                    val hold = meta?.long("hold")
                    if (hold != null) append("保持${hold}ms，$stab，置信度$conf")
                    else append("${effectiveReps}次(自动${r.autoRepCount}次), ${meta?.string("driver").orEmpty()} $phases, 幅度$rom$speed, $stab, 置信度$conf")
                    r.userNote?.let { append(", 备注:${it.take(100).replace('\n', ' ')}") }
                    append("\n")
                }
            }.trim()
        }

    fun parseReps(jsonText: String): List<RepMotionDetail> = readReps(Json.parse(jsonText))

    private fun readReps(value: JsonValue?): List<RepMotionDetail> =
        (value.asObject()?.array("reps") ?: value.asArray()).mapNotNull { item ->
            val o = item.asObject() ?: return@mapNotNull null
            RepMotionDetail(
                repIndex = o.int("repIndex") ?: 1,
                startMs = o.long("startMs") ?: 0L,
                turnMs = o.long("turnMs") ?: 0L,
                endMs = o.long("endMs") ?: 0L,
                eccentricMs = o.long("eccentricMs") ?: 0L,
                pauseMs = o.long("pauseMs") ?: 0L,
                concentricMs = o.long("concentricMs") ?: 0L,
                minAngleDeg = o.double("minAngleDeg") ?: 0.0,
                maxAngleDeg = o.double("maxAngleDeg") ?: 0.0,
                romDeg = o.double("romDeg") ?: 0.0,
                stabilityScore = o.double("stabilityScore"),
                confidence = o.double("confidence") ?: 0.0,
                isPeakTurn = o.bool("isPeakTurn") ?: false,
                side = o.string("side"),
                meanSpeed = o.double("meanSpeed"),
                speedTrace = o.array("trace").mapNotNull sample@{ point ->
                    val coords = point.asArray()
                    MotionSample(
                        coords.getOrNull(0).asLongOrNull() ?: return@sample null,
                        coords.getOrNull(1).asDoubleOrNull() ?: return@sample null,
                        coords.getOrNull(2).asDoubleOrNull() ?: return@sample null
                    )
                }
            )
        }
    fun restore(entity: SetVideoReportEntity, frames: List<PoseFrame>): MotionAnalysisReport {
        val pattern = runCatching { ExercisePattern.valueOf(entity.exercisePattern) }.getOrDefault(ExercisePattern.GENERAL)
        val root = Json.parse(entity.repsJson)
        val meta = root.asObject()
        val reps = readReps(root)
        val bio = if (meta == null) {
            // Legacy reports lack a driver trace. Never infer speed from a decimated timeline.
            PoseMotionAnalyzer.enrichSavedReport(pattern, reps, frames, entity.avgConfidence)
        } else UniversalBiometrics(
            movementType = MovementType.entries.find { it.name == meta.string("movement") } ?: MovementType.INSUFFICIENT,
            primaryDriverLabel = meta.string("driver") ?: pattern.label,
            metricUnit = meta.string("unit") ?: "°",
            phaseLabels = pattern.phaseNames,
            romConsistencyScore = KinematicExtractor.computeRomConsistency(reps),
            tempoConsistencyScore = KinematicExtractor.computeTempoConsistency(reps),
            bilateralSymmetryScore = meta.double("symmetry"),
            isometricHoldMs = meta.long("hold"),
            postureDriftDeg = meta.double("drift"),
            fatigueTrend = KinematicExtractor.computeFatigueTrend(reps),
            activeRegions = meta.array("regions").mapNotNull { it.asStringOrNull() },
            biomechanicalCues = meta.array("cues").mapNotNull { it.asStringOrNull() }
        )
        return MotionAnalysisReport(
            pattern, reps, entity.avgConfidence, entity.avgEccentricMs, entity.avgPauseMs,
            entity.avgConcentricMs, entity.avgRomDeg, entity.stabilityScore,
            reps.flatMap { r -> r.speedTrace.map { it.timestampMs to it.value } }.sortedBy { it.first },
            parseWarnings(entity.warningsJson), bio
        )
    }

    fun parseTimeline(jsonText: String): List<PoseFrame> =
        Json.parse(jsonText)?.let { value ->
            (value as? com.suyi.fit.data.backup.JsonValue.Arr)?.items?.mapNotNull { item ->
                val o = item.asObject() ?: return@mapNotNull null
                val t = o.long("t") ?: return@mapNotNull null
                val aspect = o.double("aspect")?.takeIf { it in 0.05..20.0 }?.toFloat() ?: 1f
                val ptsObj = o.obj("p") ?: return@mapNotNull null
                val map = LinkedHashMap<PoseJoint, PosePoint>()
                for ((k, v) in ptsObj.fields) {
                    val joint = runCatching { PoseJoint.valueOf(k) }.getOrNull() ?: continue
                    val arr = (v as? com.suyi.fit.data.backup.JsonValue.Arr)?.items ?: continue
                    if (arr.size < 3) continue
                    val x = (arr[0] as? com.suyi.fit.data.backup.JsonValue.Num)?.value?.toFloat() ?: continue
                    val y = (arr[1] as? com.suyi.fit.data.backup.JsonValue.Num)?.value?.toFloat() ?: continue
                    val c = (arr[2] as? com.suyi.fit.data.backup.JsonValue.Num)?.value?.toFloat() ?: continue
                    val wx = (arr.getOrNull(3) as? com.suyi.fit.data.backup.JsonValue.Num)?.value?.toFloat() ?: Float.NaN
                    val wy = (arr.getOrNull(4) as? com.suyi.fit.data.backup.JsonValue.Num)?.value?.toFloat() ?: Float.NaN
                    val wz = (arr.getOrNull(5) as? com.suyi.fit.data.backup.JsonValue.Num)?.value?.toFloat() ?: Float.NaN
                    map[joint] = PosePoint(x, y, c, wx, wy, wz, aspect)
                }
                PoseFrame(t, map)
            }
        }.orEmpty()

    fun parseWarnings(jsonText: String): List<String> =
        (Json.parse(jsonText) as? com.suyi.fit.data.backup.JsonValue.Arr)?.items
            ?.mapNotNull { it.asStringOrNull() }
            .orEmpty()

    private fun serializeReps(report: MotionAnalysisReport): String {
        val bio = report.biometrics
        return Json.write(Json.obj(
            "version" to Json.int(2),
            "driver" to Json.str(bio.primaryDriverLabel),
            "unit" to Json.str(bio.metricUnit),
            "movement" to Json.str(bio.movementType.name),
            "meanSpeed" to Json.num(report.meanSpeed),
            "symmetry" to Json.num(bio.bilateralSymmetryScore),
            "hold" to Json.long(bio.isometricHoldMs),
            "drift" to Json.num(bio.postureDriftDeg),
            "regions" to Json.arr(bio.activeRegions.map(Json::str)),
            "cues" to Json.arr(bio.biomechanicalCues.map(Json::str)),
            "reps" to Json.arr(report.reps.map { r ->
                Json.obj(
                    "repIndex" to Json.int(r.repIndex),
                    "startMs" to Json.long(r.startMs),
                    "turnMs" to Json.long(r.turnMs),
                    "endMs" to Json.long(r.endMs),
                    "eccentricMs" to Json.long(r.eccentricMs),
                    "pauseMs" to Json.long(r.pauseMs),
                    "concentricMs" to Json.long(r.concentricMs),
                    "minAngleDeg" to Json.num(r.minAngleDeg),
                    "maxAngleDeg" to Json.num(r.maxAngleDeg),
                    "romDeg" to Json.num(r.romDeg),
                    "stabilityScore" to Json.num(r.stabilityScore),
                    "confidence" to Json.num(r.confidence),
                    "isPeakTurn" to Json.bool(r.isPeakTurn),
                    "side" to Json.str(r.side),
                    "meanSpeed" to Json.num(r.meanSpeed),
                    "trace" to Json.arr(r.speedTrace.map {
                        Json.arr(listOf(Json.long(it.timestampMs), Json.num(it.value), Json.num(it.speed)))
                    })
                )
            })
        ))
    }

    private fun serializeTimeline(frames: List<PoseFrame>): String {
        // 最多均匀保留 200 帧骨架时间轴（包含首尾帧），控制数据库体积
        val sampled = if (frames.size <= 200) {
            frames
        } else {
            val last = frames.lastIndex
            List(200) { i -> frames[(i.toLong() * last / 199L).toInt()] }
        }
        return Json.write(
            Json.arr(
                sampled.map { f ->
                    val pts = f.points.entries.associate { (joint, p) ->
                        val coords = if (p.hasWorld3D) {
                            listOf(
                                Json.num((p.x * 1000.0).roundToInt() / 1000.0),
                                Json.num((p.y * 1000.0).roundToInt() / 1000.0),
                                Json.num((p.confidence * 100.0).roundToInt() / 100.0),
                                Json.num((p.wx * 1000.0).roundToInt() / 1000.0),
                                Json.num((p.wy * 1000.0).roundToInt() / 1000.0),
                                Json.num((p.wz * 1000.0).roundToInt() / 1000.0)
                            )
                        } else {
                            listOf(
                                Json.num((p.x * 1000.0).roundToInt() / 1000.0),
                                Json.num((p.y * 1000.0).roundToInt() / 1000.0),
                                Json.num((p.confidence * 100.0).roundToInt() / 100.0)
                            )
                        }
                        joint.name to Json.arr(coords)
                    }
                    Json.obj(
                        "t" to Json.long(f.timestampMs),
                        "aspect" to Json.num(f.points.values.firstOrNull()?.aspect?.toDouble()),
                        "p" to com.suyi.fit.data.backup.JsonValue.Obj(pts)
                    )
                }
            )
        )
    }

    companion object {
        const val FREE_VISION_EXERCISE_ID = "free_vision"
        const val FREE_VISION_DEFAULT_NAME = "自由动作分析"
    }
}
