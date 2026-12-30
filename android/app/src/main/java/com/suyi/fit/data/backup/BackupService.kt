package com.suyi.fit.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.suyi.fit.data.FitDatabase
import com.suyi.fit.data.entity.BlockExerciseEntity
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.data.entity.WorkoutBlockEntity
import com.suyi.fit.data.entity.WorkoutDayEntity
import com.suyi.fit.data.entity.WorkoutSessionEntity
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.MuscleGroup
import com.suyi.fit.domain.SessionStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 本地全量备份/恢复（SAF，零网络）。
 * 同时兼容两个入口：v2 自身备份（fit-v2-backup）与 v1 旧备份（fit-export）。
 */
class BackupService(
    private val context: Context,
    private val database: FitDatabase
) {
    private data class BackupSnapshot(
        val days: List<WorkoutDayEntity>,
        val blocks: List<WorkoutBlockEntity>,
        val slots: List<BlockExerciseEntity>,
        val exercises: List<ExerciseMasterEntity>,
        val sessions: List<WorkoutSessionEntity>,
        val sets: List<LoggedSetEntity>
    )

    private val legacyImporter = LegacyV1Importer(database)

    suspend fun exportJson(): String = withContext(Dispatchers.IO) {
        val snapshot = database.withTransaction {
            val plan = database.workoutPlanDao()
            val history = database.sessionExecutionDao()
            BackupSnapshot(plan.allDaysIncludingArchived(), plan.allBlocks(), plan.allSlots(),
                plan.allExercises(), history.allSessions(), history.allSets())
        }
        val (days, blocks, slots, exercises, sessions, sets) = snapshot

        val root = Json.obj(
            "format" to Json.str(FORMAT_V2),
            "version" to Json.int(2),
            "exportedAt" to Json.str(Instant.now().toString()),
            "template" to Json.obj(
                "days" to Json.arr(days.map { dayJson(it) }),
                "blocks" to Json.arr(blocks.map { blockJson(it) }),
                "slots" to Json.arr(slots.map { slotJson(it) }),
                "exercises" to Json.arr(exercises.map { exerciseJson(it) })
            ),
            "sessions" to Json.arr(sessions.map { sessionJson(it) }),
            "sets" to Json.arr(sets.map { setJson(it) })
        )
        Json.write(root)
    }

    suspend fun importJson(text: String, overwriteTemplates: Boolean = true): ImportReport {
        if (text.length > Invariants.MAX_IMPORT_BYTES) {
            return ImportReport.failure("备份文件超过 16MB 上限")
        }
        val root = Json.parse(text)?.asObject() ?: return ImportReport.failure("不是合法 JSON")
        return try {
            when (root.string("format")) {
                FORMAT_V2 -> importV2(root, overwriteTemplates)
                "fit-export" -> legacyImporter.import(text)
                else -> ImportReport.failure("无法识别的备份格式")
            }
        } catch (_: android.database.sqlite.SQLiteException) {
            ImportReport.failure("备份关联不完整或存储空间不足，导入已回滚")
        } catch (_: IllegalArgumentException) {
            ImportReport.failure("备份字段不完整或数值越界，导入已回滚")
        }
    }

    private suspend fun importV2(root: JsonValue.Obj, overwriteTemplates: Boolean): ImportReport {
        var sessions = 0
        var sets = 0
        var duplicates = 0
        var templatesTouched = 0
        database.withTransaction {
            val planDao = database.workoutPlanDao()
            val sessionDao = database.sessionExecutionDao()
            val template = if (overwriteTemplates) root.obj("template") else null
            fun required(value: String?) = requireNotNull(value?.takeIf { it.isNotBlank() })

            for (value in template?.array("exercises").orEmpty()) {
                val obj = requireNotNull(value.asObject())
                val id = required(obj.string("id"))
                val entity = ExerciseMasterEntity(
                    id = id,
                    name = required(obj.string("name")),
                    primaryMetric = metricOf(obj.string("primaryMetric")),
                    laterality = lateralityOf(obj.string("laterality")),
                    unitSuffix = obj.string("unitSuffix"),
                    latestWeightKg = obj.double("latestWeightKg"),
                    isArchived = obj.bool("isArchived") ?: false,
                    muscleGroup = MuscleGroup.from(obj.string("muscleGroup")).name
                )
                planDao.upsertExercise(entity)
                templatesTouched++
            }
            for (value in template?.array("days").orEmpty()) {
                val obj = requireNotNull(value.asObject())
                val id = required(obj.string("id"))
                val entity = WorkoutDayEntity(
                    id = id,
                    title = obj.string("title") ?: "训练日",
                    subtitle = obj.string("subtitle") ?: "",
                    sortOrder = obj.int("sortOrder") ?: 0,
                    isArchived = obj.bool("isArchived") ?: false
                )
                planDao.upsertDay(entity)
                templatesTouched++
            }
            for (value in template?.array("blocks").orEmpty()) {
                val obj = requireNotNull(value.asObject())
                val id = required(obj.string("id"))
                val dayId = required(obj.string("dayId"))
                val entity = WorkoutBlockEntity(
                    id = id,
                    dayId = dayId,
                    blockType = blockTypeOf(obj.string("blockType")),
                    targetRoundsMin = obj.int("targetRoundsMin") ?: 1,
                    targetRoundsMax = obj.int("targetRoundsMax") ?: 1,
                    restAfterRoundSec = obj.int("restAfterRoundSec") ?: 90,
                    sortOrder = obj.int("sortOrder") ?: 0
                )
                require(entity.targetRoundsMin in 1..100 && entity.targetRoundsMax in entity.targetRoundsMin..100)
                require(entity.restAfterRoundSec in 0..3600)
                planDao.upsertBlock(entity)
                templatesTouched++
            }
            for (value in template?.array("slots").orEmpty()) {
                val obj = requireNotNull(value.asObject())
                val id = required(obj.string("id"))
                val blockId = required(obj.string("blockId"))
                val exerciseId = required(obj.string("exerciseId"))
                val entity = BlockExerciseEntity(
                    id = id,
                    blockId = blockId,
                    exerciseId = exerciseId,
                    code = obj.string("code") ?: "?",
                    targetWeightKg = obj.double("targetWeightKg"),
                    targetRepsMin = obj.int("targetRepsMin"),
                    targetRepsMax = obj.int("targetRepsMax"),
                    clusterPattern = obj.string("clusterPattern"),
                    intraSetRestSec = obj.int("intraSetRestSec"),
                    targetDurationSecMin = obj.int("targetDurationSecMin"),
                    targetDurationSecMax = obj.int("targetDurationSecMax"),
                    targetDistanceMeters = obj.double("targetDistanceMeters"),
                    cueText = obj.string("cueText"),
                    finalSetCueText = obj.string("finalSetCueText"),
                    sortOrder = obj.int("sortOrder") ?: 0
                )
                planDao.upsertSlot(entity)
                templatesTouched++
            }

            for (value in root.array("sessions")) {
                val obj = requireNotNull(value.asObject())
                val id = required(obj.string("id"))
                if (sessionDao.sessionCount(id) > 0) {
                    duplicates++
                    continue
                }
                val inserted = sessionDao.insertSessionIgnore(
                    WorkoutSessionEntity(
                        id = id,
                        dayIdSnapshot = obj.string("dayIdSnapshot") ?: "v2_imported",
                        dayTitleSnapshot = obj.string("dayTitleSnapshot") ?: "导入训练",
                        // 备份没有会话游标，外部未完成训练只恢复已打卡的历史。
                        status = when (val status = statusOf(obj.string("status"))) {
                            SessionStatus.ACTIVE, SessionStatus.PAUSED -> SessionStatus.ABORTED
                            else -> status
                        },
                        excludedFromStats = when (statusOf(obj.string("status"))) {
                            SessionStatus.ACTIVE, SessionStatus.PAUSED -> true
                            SessionStatus.ABORTED -> obj.bool("excludedFromStats") ?: true
                            SessionStatus.COMPLETED -> obj.bool("excludedFromStats") ?: false
                        },
                        startedAt = requireNotNull(obj.long("startedAt")),
                        lastActiveAt = obj.long("lastActiveAt") ?: 0L,
                        finishedAt = obj.long("finishedAt"),
                        activeBlockId = null,
                        activeRoundIndex = 0,
                        activeSlotIndex = 0
                    )
                )
                if (inserted != -1L) sessions++
            }

            for (value in root.array("sets")) {
                val obj = requireNotNull(value.asObject())
                val id = required(obj.string("id"))
                val logged = LoggedSetEntity(
                    id = id,
                    sessionId = required(obj.string("sessionId")),
                    exerciseId = required(obj.string("exerciseId")),
                    exerciseNameSnapshot = obj.string("exerciseNameSnapshot") ?: "动作",
                    blockIdSnapshot = obj.string("blockIdSnapshot") ?: "imported",
                    blockLabelSnapshot = obj.string("blockLabelSnapshot") ?: "组合",
                    blockTypeSnapshot = blockTypeOf(obj.string("blockTypeSnapshot")),
                    primaryMetricSnapshot = metricOf(obj.string("primaryMetricSnapshot")),
                    lateralitySnapshot = lateralityOf(obj.string("lateralitySnapshot")),
                    roundIndex = obj.int("roundIndex") ?: 1,
                    isClusterSet = obj.bool("isClusterSet") ?: false,
                    clusterSplitsDone = obj.string("clusterSplitsDone"),
                    actualWeightKg = obj.double("actualWeightKg"),
                    actualReps = obj.int("actualReps"),
                    actualDurationSec = obj.int("actualDurationSec"),
                    actualDistanceMeters = obj.double("actualDistanceMeters"),
                    isWarmup = obj.bool("isWarmup") ?: false,
                    completedAt = requireNotNull(obj.long("completedAt")),
                    rpe = obj.int("rpe")?.coerceIn(1, 10)
                )
                if (sessionDao.insertSetIgnore(logged) != -1L) sets++
            }
            if (sets > 0 || templatesTouched > 0) sessionDao.refreshExcludedWeights()
        }
        if (sessions == 0 && duplicates == 0 && sets == 0 && templatesTouched == 0) {
            return ImportReport.failure("备份中没有可恢复的数据")
        }
        return ImportReport(sessions, sets, duplicates, 0)
    }

    suspend fun exportTo(uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = exportJson().toByteArray(Charsets.UTF_8)
            val stream = context.contentResolver.openOutputStream(uri)
                ?: error("无法写入目标文件")
            stream.use { it.write(payload) }
        }
    }

    /** 导出人类可读 Markdown 训练日志（按时间倒序，过滤空会话，零第三方依赖）。 */
    suspend fun exportMarkdown(): String = withContext(Dispatchers.IO) {
        val sessionDao = database.sessionExecutionDao()
        val sessions = sessionDao.allSessions()
            .filter { !it.excludedFromStats && (it.status == SessionStatus.COMPLETED || it.status == SessionStatus.ABORTED) }
            .sortedByDescending { it.startedAt }
        val setsBySession = sessionDao.allSets().groupBy { it.sessionId }
        val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
        val sb = StringBuilder()
        sb.append("# Fit 训练日志\n\n")
        var written = 0
        for (session in sessions) {
            val sets = setsBySession[session.id].orEmpty()
            if (sets.none { !it.isWarmup }) continue
            written++
            val working = sets.filter { !it.isWarmup }
            val volume = working.sumOf { s ->
                val mult = if (s.lateralitySnapshot == Laterality.UNILATERAL) 2.0 else 1.0
                (s.actualWeightKg ?: 0.0).coerceAtLeast(0.0) * (s.actualReps ?: 0) * mult
            }.roundToInt()
            val durationMin = session.finishedAt?.let { ((it - session.startedAt) / 60_000L).coerceAtLeast(1L) }
            sb.append("## ").append(dateFormatter.format(Instant.ofEpochMilli(session.startedAt)))
                .append(" · ").append(session.dayTitleSnapshot).append("\n")
            sb.append("- 正式组：").append(working.size)
                .append(" 组 · 总容量：").append(volume).append(" kg")
            if (durationMin != null) sb.append(" · 时长：").append(durationMin).append(" 分钟")
            sb.append("\n\n")
            for (set in sets) {
                val tag = if (set.isWarmup) "[热身] " else ""
                val lat = if (set.lateralitySnapshot == Laterality.UNILATERAL) "（单侧）" else ""
                val detail = when (set.primaryMetricSnapshot) {
                    MetricType.WEIGHT_REPS -> {
                        val w = set.actualWeightKg?.let { Invariants.formatWeight(it) + "kg" } ?: "自重"
                        val r = set.clusterSplitsDone ?: (set.actualReps?.toString() ?: "")
                        "$w × $r"
                    }
                    MetricType.ISOMETRIC_SEC -> {
                        val w = set.actualWeightKg?.let { Invariants.formatWeight(it) + "kg · " } ?: ""
                        "$w${set.actualDurationSec ?: 0} 秒"
                    }
                    MetricType.DISTANCE_M -> {
                        val w = set.actualWeightKg?.let { Invariants.formatWeight(it) + "kg · " } ?: ""
                        val d = set.actualDistanceMeters?.let { Invariants.formatWeight(it) } ?: "0"
                        "$w$d 米"
                    }
                }
                val rpeTag = set.rpe?.let { " · RPE " + it } ?: ""
                sb.append("- ").append(tag).append(set.blockLabelSnapshot).append(" · ")
                    .append(set.exerciseNameSnapshot).append(lat)
                    .append(" · R").append(set.roundIndex).append("：").append(detail).append(rpeTag).append("\n")
            }
            sb.append("\n")
        }
        if (written == 0) {
            sb.append("暂无训练记录。\n")
        }
        sb.toString()
    }

    suspend fun exportMarkdownTo(uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = exportMarkdown().toByteArray(Charsets.UTF_8)
            val stream = context.contentResolver.openOutputStream(uri)
                ?: error("无法写入目标文件")
            stream.use { it.write(payload) }
        }
    }

    suspend fun importFrom(uri: Uri, overwriteTemplates: Boolean = true): ImportReport = withContext(Dispatchers.IO) {
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(64 * 1024)
                val builder = java.io.ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > Invariants.MAX_IMPORT_BYTES) return@withContext ImportReport.failure("备份文件超过 16MB 上限")
                    builder.write(buffer, 0, read)
                }
                builder.toString("UTF-8")
            }
        }.getOrNull() ?: return@withContext ImportReport.failure("读取备份文件失败")

        importJson(text, overwriteTemplates)
    }

    fun suggestedFileName(prefix: String): String =
        prefix + "-" + Instant.now().toString().replace(':', '-').take(19) + ".json"

    // ---- 序列化 ----

    private fun dayJson(day: WorkoutDayEntity) = Json.obj(
        "id" to Json.str(day.id),
        "title" to Json.str(day.title),
        "subtitle" to Json.str(day.subtitle),
        "sortOrder" to Json.int(day.sortOrder),
        "isArchived" to Json.bool(day.isArchived)
    )

    private fun blockJson(block: WorkoutBlockEntity) = Json.obj(
        "id" to Json.str(block.id),
        "dayId" to Json.str(block.dayId),
        "blockType" to Json.str(block.blockType.name),
        "targetRoundsMin" to Json.int(block.targetRoundsMin),
        "targetRoundsMax" to Json.int(block.targetRoundsMax),
        "restAfterRoundSec" to Json.int(block.restAfterRoundSec),
        "sortOrder" to Json.int(block.sortOrder)
    )

    private fun slotJson(slot: BlockExerciseEntity) = Json.obj(
        "id" to Json.str(slot.id),
        "blockId" to Json.str(slot.blockId),
        "exerciseId" to Json.str(slot.exerciseId),
        "code" to Json.str(slot.code),
        "targetWeightKg" to Json.num(slot.targetWeightKg),
        "targetRepsMin" to Json.int(slot.targetRepsMin),
        "targetRepsMax" to Json.int(slot.targetRepsMax),
        "clusterPattern" to Json.str(slot.clusterPattern),
        "intraSetRestSec" to Json.int(slot.intraSetRestSec),
        "targetDurationSecMin" to Json.int(slot.targetDurationSecMin),
        "targetDurationSecMax" to Json.int(slot.targetDurationSecMax),
        "targetDistanceMeters" to Json.num(slot.targetDistanceMeters),
        "cueText" to Json.str(slot.cueText),
        "finalSetCueText" to Json.str(slot.finalSetCueText),
        "sortOrder" to Json.int(slot.sortOrder)
    )

    private fun exerciseJson(exercise: ExerciseMasterEntity) = Json.obj(
        "id" to Json.str(exercise.id),
        "name" to Json.str(exercise.name),
        "primaryMetric" to Json.str(exercise.primaryMetric.name),
        "laterality" to Json.str(exercise.laterality.name),
        "unitSuffix" to Json.str(exercise.unitSuffix),
        "latestWeightKg" to Json.num(exercise.latestWeightKg),
        "isArchived" to Json.bool(exercise.isArchived),
        "muscleGroup" to Json.str(exercise.muscleGroup)
    )

    private fun sessionJson(session: WorkoutSessionEntity) = Json.obj(
        "id" to Json.str(session.id),
        "dayIdSnapshot" to Json.str(session.dayIdSnapshot),
        "dayTitleSnapshot" to Json.str(session.dayTitleSnapshot),
        "status" to Json.str(session.status.name),
        "startedAt" to Json.long(session.startedAt),
        "excludedFromStats" to Json.bool(session.excludedFromStats),
        "lastActiveAt" to Json.long(session.lastActiveAt),
        "finishedAt" to Json.long(session.finishedAt)
    )

    private fun setJson(set: LoggedSetEntity) = Json.obj(
        "id" to Json.str(set.id),
        "sessionId" to Json.str(set.sessionId),
        "exerciseId" to Json.str(set.exerciseId),
        "exerciseNameSnapshot" to Json.str(set.exerciseNameSnapshot),
        "blockIdSnapshot" to Json.str(set.blockIdSnapshot),
        "blockLabelSnapshot" to Json.str(set.blockLabelSnapshot),
        "blockTypeSnapshot" to Json.str(set.blockTypeSnapshot.name),
        "primaryMetricSnapshot" to Json.str(set.primaryMetricSnapshot.name),
        "lateralitySnapshot" to Json.str(set.lateralitySnapshot.name),
        "roundIndex" to Json.int(set.roundIndex),
        "isClusterSet" to Json.bool(set.isClusterSet),
        "clusterSplitsDone" to Json.str(set.clusterSplitsDone),
        "actualWeightKg" to Json.num(set.actualWeightKg),
        "actualReps" to Json.int(set.actualReps),
        "actualDurationSec" to Json.int(set.actualDurationSec),
        "actualDistanceMeters" to Json.num(set.actualDistanceMeters),
        "isWarmup" to Json.bool(set.isWarmup),
        "completedAt" to Json.long(set.completedAt),
        "rpe" to Json.int(set.rpe)
    )

    private fun metricOf(raw: String?): MetricType =
        raw?.let { runCatching { MetricType.valueOf(it) }.getOrNull() } ?: MetricType.WEIGHT_REPS

    private fun lateralityOf(raw: String?): Laterality =
        raw?.let { runCatching { Laterality.valueOf(it) }.getOrNull() } ?: Laterality.BILATERAL

    private fun blockTypeOf(raw: String?): BlockType =
        raw?.let { runCatching { BlockType.valueOf(it) }.getOrNull() } ?: BlockType.STRAIGHT

    private fun statusOf(raw: String?): SessionStatus =
        raw?.let { runCatching { SessionStatus.valueOf(it) }.getOrNull() } ?: SessionStatus.COMPLETED

    companion object {
        const val FORMAT_V2 = "fit-v2-backup"
    }
}
