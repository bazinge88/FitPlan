package com.suyi.fit.data.backup

import androidx.room.withTransaction
import com.suyi.fit.data.FitDatabase
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.data.entity.WorkoutSessionEntity
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.SessionStatus
import java.util.UUID

/**
 * v1（fit-export v1，IndexedDB 快照）无损导入器。
 *
 * 两条硬规则：
 * 1. set.reps 在 v1 里是重载字段 —— seconds 存秒、meters 存米、其余才是次数。
 *    必须按 plan.metric 分流，否则等长/距离历史会整体错位。
 * 2. v1 的 exercise.id 是槽位 ID，必须经 LegacySlotMap 映射到 ex_* 主档，
 *    否则跨日曲线与 PR 会被切成互不相干的碎片。
 *
 * 幂等：会话主键 + 确定性组 ID，重复导入同一份备份不会产生脏数据。
 */
class LegacyV1Importer(private val database: FitDatabase) {

    suspend fun import(json: String): ImportReport {
        if (json.length > Invariants.MAX_IMPORT_BYTES) {
            return ImportReport.failure("备份文件超过 " + (Invariants.MAX_IMPORT_BYTES / 1024 / 1024) + "MB 上限")
        }
        val root = Json.parse(json)?.asObject()
            ?: return ImportReport.failure("不是合法 JSON")
        if (root.string("format") != "fit-export") {
            return ImportReport.failure("不是 v1 备份（缺少 format=fit-export）")
        }
        val version = root.int("version") ?: 0
        if (version !in 1..1) {
            return ImportReport.failure("v1 备份版本不支持：" + version)
        }

        val states = ArrayList<JsonValue.Obj>()
        root.array("archives").forEach { item -> item.asObject()?.let(states::add) }
        root.obj("current")?.let(states::add)
        if (states.isEmpty()) return ImportReport.failure("备份里没有任何训练会话")

        var sessionsImported = 0
        var setsImported = 0
        var duplicates = 0
        var customExercises = 0

        database.withTransaction {
            val sessionDao = database.sessionExecutionDao()
            val planDao = database.workoutPlanDao()

            for (state in states) {
                val sessionValue = state.obj("session") ?: continue
                val sessionId = sessionValue.string("id")?.takeIf { it.isNotBlank() } ?: continue
                if (sessionDao.sessionCount(sessionId) > 0) {
                    duplicates++
                    continue
                }
                val startedAt = sessionValue.long("startedAtMs") ?: continue
                val updatedAt = sessionValue.long("updatedAtMs") ?: startedAt
                val plan = sessionValue.obj("plan")
                val finishedAt = state.long("archivedAtMs") ?: state.long("archivedAtMsForCurrent") ?: updatedAt
                val dayTitle = plan?.string("title")?.takeIf { it.isNotBlank() } ?: "导入训练"

                val sessionEntity = WorkoutSessionEntity(
                    id = sessionId,
                    dayIdSnapshot = LegacySlotMap.resolveDayId(plan?.string("dayId")),
                    dayTitleSnapshot = Invariants.normaliseName(dayTitle),
                    status = SessionStatus.COMPLETED,
                    startedAt = startedAt,
                    lastActiveAt = updatedAt,
                    finishedAt = finishedAt,
                    activeBlockId = null,
                    activeRoundIndex = 0,
                    activeSlotIndex = 0
                )
                if (sessionDao.insertSessionIgnore(sessionEntity) == -1L) {
                    duplicates++
                    continue
                }
                sessionsImported++

                for (exerciseValue in sessionValue.array("exercises")) {
                    val exercise = exerciseValue.asObject() ?: continue
                    val v1Id = exercise.string("id")?.takeIf { it.isNotBlank() } ?: continue
                    val rawName = exercise.string("name")?.takeIf { it.isNotBlank() } ?: continue
                    val name = Invariants.normaliseName(rawName).ifBlank { "导入动作" }
                    val planMeta = exercise.obj("plan")
                    val metric = metricOf(planMeta?.string("metric"))
                    val laterality = if (planMeta?.bool("perSide") == true) Laterality.UNILATERAL else Laterality.BILATERAL
                    val masterId = LegacySlotMap.resolveMasterId(v1Id, name)
                    if (!LegacySlotMap.isKnownSlot(v1Id) && planDao.exercise(masterId) == null) {
                        planDao.insertExercise(
                            ExerciseMasterEntity(
                                id = masterId,
                                name = name,
                                primaryMetric = metric,
                                laterality = laterality,
                                unitSuffix = null,
                                latestWeightKg = null
                            )
                        )
                        customExercises++
                    }

                    val blockLabel = Invariants.normaliseName(planMeta?.string("blockTitle") ?: "导入组合")
                    val blockType = blockTypeOf(planMeta?.string("blockKind"))
                    val roundIndex = (planMeta?.int("round") ?: 1).coerceIn(1, 99)
                    val clusterPattern = detectClusterPattern(planMeta?.string("targetLabel"))
                    val blockKey = planMeta?.string("blockId") ?: "imported_block"

                    var setIndex = 0
                    for (setValue in exercise.array("sets")) {
                        val set = setValue.asObject() ?: continue
                        val completedAt = set.long("completedAtMs") ?: continue
                        val reps = set.int("reps") ?: continue
                        setIndex++
                        val weightTenths = set.int("weightTenths") ?: 0
                        val weightKg = if (weightTenths <= 0) null else Invariants.clampWeightKg(weightTenths / 10.0)

                        // 陷阱 1：按 metric 分流重载字段
                        val actualReps: Int?
                        val durationSec: Int?
                        val distanceMeters: Double?
                        when (metric) {
                            MetricType.ISOMETRIC_SEC -> {
                                actualReps = null
                                durationSec = Invariants.clampDurationSec(reps)
                                distanceMeters = null
                            }
                            MetricType.DISTANCE_M -> {
                                actualReps = null
                                durationSec = null
                                distanceMeters = Invariants.clampDistanceMeters(reps.toDouble())
                            }
                            MetricType.WEIGHT_REPS -> {
                                actualReps = Invariants.clampReps(reps)
                                durationSec = null
                                distanceMeters = null
                            }
                        }

                        val setId = UUID.nameUUIDFromBytes(
                            ("v1|" + sessionId + "|" + v1Id + "|" + completedAt + "|" + setIndex).toByteArray()
                        ).toString()

                        val logged = LoggedSetEntity(
                            id = setId,
                            sessionId = sessionId,
                            exerciseId = masterId,
                            exerciseNameSnapshot = name,
                            blockIdSnapshot = blockKey,
                            blockLabelSnapshot = blockLabel,
                            blockTypeSnapshot = blockType,
                            primaryMetricSnapshot = metric,
                            lateralitySnapshot = laterality,
                            roundIndex = roundIndex,
                            isClusterSet = clusterPattern != null,
                            clusterSplitsDone = clusterPattern,
                            actualWeightKg = weightKg,
                            actualReps = actualReps,
                            actualDurationSec = durationSec,
                            actualDistanceMeters = distanceMeters,
                            isWarmup = false,
                            completedAt = completedAt
                        )
                        if (sessionDao.insertSetIgnore(logged) != -1L) setsImported++
                    }
                }
            }
        }

        if (sessionsImported == 0 && duplicates == 0) {
            return ImportReport.failure("备份中没有可识别的已完成训练")
        }
        return ImportReport(
            sessionsImported = sessionsImported,
            setsImported = setsImported,
            duplicateSessions = duplicates,
            customExercises = customExercises
        )
    }

    private fun metricOf(raw: String?): MetricType = when (raw) {
        "seconds" -> MetricType.ISOMETRIC_SEC
        "meters" -> MetricType.DISTANCE_M
        else -> MetricType.WEIGHT_REPS
    }

    private fun blockTypeOf(raw: String?): BlockType = when (raw) {
        "superset" -> BlockType.SUPERSET
        "triset" -> BlockType.TRISET
        else -> BlockType.STRAIGHT
    }

    /** 从 v1 的 targetLabel（如 "3+3 次/侧"）识别群聚形态。 */
    private fun detectClusterPattern(targetLabel: String?): String? {
        if (targetLabel == null) return null
        val filtered = targetLabel.filter { it.isDigit() || it == '+' }
        val parts = filtered.split('+').filter { it.isNotEmpty() }
        if (parts.size != 2) return null
        val first = parts[0].toIntOrNull() ?: return null
        val second = parts[1].toIntOrNull() ?: return null
        if (first <= 0 || second <= 0) return null
        return first.toString() + "+" + second
    }
}
