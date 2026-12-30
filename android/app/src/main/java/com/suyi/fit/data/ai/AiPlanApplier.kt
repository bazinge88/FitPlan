package com.suyi.fit.data.ai

import androidx.room.withTransaction
import com.suyi.fit.data.FitDatabase
import com.suyi.fit.data.PlanRepository
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.data.backup.Json
import com.suyi.fit.data.backup.array
import com.suyi.fit.data.backup.asObject
import com.suyi.fit.data.backup.bool
import com.suyi.fit.data.backup.double
import com.suyi.fit.data.backup.int
import com.suyi.fit.data.backup.obj
import com.suyi.fit.data.backup.string
import com.suyi.fit.data.entity.AiPlanRevisionEntity
import com.suyi.fit.data.entity.BlockExerciseEntity
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.data.entity.WorkoutBlockEntity
import com.suyi.fit.data.entity.WorkoutDayEntity
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.MuscleGroup
import com.suyi.fit.domain.ai.AiPlanDiff
import com.suyi.fit.domain.ai.AiPlanOperation
import com.suyi.fit.domain.ai.AiPlanProposal
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * 事务性应用 AI 计划变更与一键撤回原计划。
 * 只改模板层，绝不污染 logged_sets 历史快照。
 */
class AiPlanApplier(private val database: FitDatabase) {

    fun observeLatestRevision(): Flow<AiPlanRevisionEntity?> =
        database.aiRevisionDao().observeLatestActive()

    suspend fun latestRevision(): AiPlanRevisionEntity? =
        database.aiRevisionDao().latestActive()

    suspend fun applyProposal(
        promptSummary: String,
        proposal: AiPlanProposal,
        diffs: List<AiPlanDiff>,
        nowMs: Long = System.currentTimeMillis(),
        expectedDays: List<PlanDay> = emptyList()
    ): Result<String> = withContext(Dispatchers.IO) {
        if (proposal.operations.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("没有需要写入模板的修改"))
        }
        runCatching {
            val revisionId = UUID.randomUUID().toString()
            database.withTransaction {
                val planDao = database.workoutPlanDao()
                val plans = PlanRepository(planDao)
                if (expectedDays.isNotEmpty()) {
                    val activeIds = planDao.allDays().map { it.day.id }
                    check(expectedDays.all { it.id in activeIds && plans.day(it.id) == it }) {
                        "训练计划或负重记录已变化，请重新生成建议"
                    }
                }
                val snapshotJson = exportTemplateSnapshot(
                    days = planDao.allDaysIncludingArchived(),
                    blocks = planDao.allBlocks(),
                    slots = planDao.allSlots(),
                    exercises = planDao.allExercises()
                )
                for (op in proposal.operations) {
                    when (op) {
                        is AiPlanOperation.UpdateBlock -> {
                            val block = planDao.block(op.blockId) ?: error("原动作块已删除")
                            val min = (op.roundsMin ?: block.targetRoundsMin).coerceIn(1, Invariants.MAX_ROUNDS)
                            val max = (op.roundsMax ?: maxOf(block.targetRoundsMax, min)).coerceIn(min, Invariants.MAX_ROUNDS)
                            val rest = (op.restAfterRoundSec ?: block.restAfterRoundSec).coerceIn(15, 600)
                            planDao.updateBlock(block.copy(targetRoundsMin = min, targetRoundsMax = max, restAfterRoundSec = rest))
                        }

                        is AiPlanOperation.UpdateSlot -> {
                            val slot = planDao.slot(op.slotId) ?: error("原动作已删除")
                            planDao.updateSlot(
                                slot.copy(
                                    targetWeightKg = op.targetWeightKg ?: slot.targetWeightKg,
                                    targetRepsMin = op.repsMin ?: slot.targetRepsMin,
                                    targetRepsMax = op.repsMax ?: op.repsMin ?: slot.targetRepsMax,
                                    targetDurationSecMin = op.durationMin ?: slot.targetDurationSecMin,
                                    targetDurationSecMax = op.durationMin ?: slot.targetDurationSecMax,
                                    targetDistanceMeters = op.distanceMeters ?: slot.targetDistanceMeters,
                                    cueText = op.cueText ?: slot.cueText
                                )
                            )
                        }

                        is AiPlanOperation.ReplaceSlot -> {
                            val slot = planDao.slot(op.slotId) ?: error("原动作已删除")
                            val exId = findOrCreateExercise(
                                planDao = planDao,
                                name = op.newExerciseName,
                                metric = op.metric,
                                laterality = op.laterality,
                                muscleGroup = op.muscleGroup,
                                weightKg = op.targetWeightKg
                            )
                            planDao.updateSlot(
                                slot.copy(
                                    exerciseId = exId,
                                    clusterPattern = null, intraSetRestSec = null,
                                    cueText = null, finalSetCueText = null,
                                    targetWeightKg = op.targetWeightKg,
                                    targetRepsMin = if (op.metric == MetricType.WEIGHT_REPS) (op.repsMin ?: 8) else null,
                                    targetRepsMax = if (op.metric == MetricType.WEIGHT_REPS) (op.repsMax ?: op.repsMin ?: 8) else null,
                                    targetDurationSecMin = op.durationMin,
                                    targetDurationSecMax = op.durationMin,
                                    targetDistanceMeters = op.distanceMeters
                                )
                            )
                        }

                        is AiPlanOperation.AddSlot -> {
                            val block = planDao.block(op.blockId) ?: error("原动作块已删除")
                            val existing = planDao.slotsForBlock(op.blockId)
                            val exId = findOrCreateExercise(
                                planDao = planDao,
                                name = op.exerciseName,
                                metric = op.metric,
                                laterality = op.laterality,
                                muscleGroup = op.muscleGroup,
                                weightKg = op.targetWeightKg
                            )
                            val prefix = existing.firstOrNull()?.code?.take(1)?.uppercase()
                                ?: ('A' + (block.sortOrder - 1).coerceIn(0, 25)).toString()
                            planDao.insertSlots(
                                listOf(
                                    BlockExerciseEntity(
                                        id = "${op.blockId}_ai_${UUID.randomUUID().toString().take(8)}",
                                        blockId = op.blockId,
                                        exerciseId = exId,
                                        code = prefix + (existing.size + 1),
                                        targetWeightKg = op.targetWeightKg,
                                        targetRepsMin = if (op.metric == MetricType.WEIGHT_REPS) (op.repsMin ?: 8) else null,
                                        targetRepsMax = if (op.metric == MetricType.WEIGHT_REPS) (op.repsMax ?: op.repsMin ?: 8) else null,
                                        targetDurationSecMin = op.durationMin,
                                        targetDurationSecMax = op.durationMin,
                                        targetDistanceMeters = op.distanceMeters,
                                        sortOrder = (existing.maxOfOrNull { it.sortOrder } ?: 0) + 1
                                    )
                                )
                            )
                        }

                        is AiPlanOperation.RemoveSlot -> {
                            planDao.deleteSlot(op.slotId)
                        }

                        is AiPlanOperation.ReorderBlocks -> {
                            op.blockIdsInOrder.forEachIndexed { idx, blockId ->
                                planDao.updateBlockSortOrder(blockId, idx + 1)
                            }
                        }

                        is AiPlanOperation.CreateDay -> {
                            val activeDays = planDao.allDays().map { it.day }
                            val nextOrder = (activeDays.maxOfOrNull { it.sortOrder } ?: 0) + 1
                            val dayId = "v2_day_ai_${UUID.randomUUID().toString().take(8)}"
                            planDao.insertDay(
                                WorkoutDayEntity(
                                    id = dayId,
                                    title = op.title,
                                    subtitle = op.subtitle,
                                    sortOrder = nextOrder,
                                    isArchived = false
                                )
                            )
                            op.blocks.forEachIndexed { bIdx, bSpec ->
                                val blockId = "${dayId}_b_${bIdx + 1}"
                                planDao.insertBlocks(
                                    listOf(
                                        WorkoutBlockEntity(
                                            id = blockId,
                                            dayId = dayId,
                                            blockType = bSpec.type,
                                            targetRoundsMin = bSpec.roundsMin,
                                            targetRoundsMax = bSpec.roundsMax,
                                            restAfterRoundSec = bSpec.restAfterRoundSec,
                                            sortOrder = bIdx + 1
                                        )
                                    )
                                )
                                val prefix = ('A' + bIdx.coerceIn(0, 25)).toString()
                                val slotEntities = bSpec.slots.mapIndexed { sIdx, sSpec ->
                                    val exId = findOrCreateExercise(
                                        planDao = planDao,
                                        name = sSpec.exerciseName,
                                        metric = sSpec.metric,
                                        laterality = sSpec.laterality,
                                        muscleGroup = sSpec.muscleGroup,
                                        weightKg = sSpec.targetWeightKg
                                    )
                                    BlockExerciseEntity(
                                        id = "${blockId}_s_${sIdx + 1}",
                                        blockId = blockId,
                                        exerciseId = exId,
                                        code = if (bSpec.slots.size > 1) "$prefix${sIdx + 1}" else "${bIdx + 1}",
                                        targetWeightKg = sSpec.targetWeightKg,
                                        targetRepsMin = sSpec.repsMin,
                                        targetRepsMax = sSpec.repsMax,
                                        targetDurationSecMin = sSpec.durationMin,
                                        targetDurationSecMax = sSpec.durationMin,
                                        targetDistanceMeters = sSpec.distanceMeters,
                                        sortOrder = sIdx + 1
                                    )
                                }
                                planDao.insertSlots(slotEntities)
                            }
                        }
                    }
                }
                val diffText = diffs.joinToString("\n") { "${it.scope}: ${it.before} -> ${it.after}" }
                database.aiRevisionDao().insert(
                    AiPlanRevisionEntity(
                        id = revisionId,
                        createdAt = nowMs,
                        promptSummary = promptSummary.trim().take(120),
                        aiExplanation = proposal.explanation.take(1000),
                        diffSummary = diffText.take(2000),
                        templateSnapshotJson = Json.write(Json.obj(
                            "before" to snapshotJson,
                            "after" to templateStructure()
                        )),
                        reverted = false
                    )
                )

            }
            revisionId
        }
    }

    suspend fun revertLastRevision(expectedId: String? = null): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            database.withTransaction {
                val revision = database.aiRevisionDao().latestActive() ?: error("没有可撤回的 AI 修改记录")
                check(expectedId == null || expectedId == revision.id) { "修订记录已更新，请重新确认" }
                val snapshot = Json.parse(revision.templateSnapshotJson)?.asObject() ?: error("修订快照损坏，无法撤回")
                val root = snapshot.obj("before") ?: error("旧版修订缺少变更后快照，无法安全撤回，请手动编辑模板")
                check(snapshot.obj("after") == templateStructure()) {
                    "应用 AI 后又修改过模板，为保留后续编辑，本次未撤回"
                }
                val planDao = database.workoutPlanDao()
                val snapDays = root.array("days").mapNotNull { it.asObject() }
                val snapBlocks = root.array("blocks").mapNotNull { it.asObject() }
                val snapSlots = root.array("slots").mapNotNull { it.asObject() }
                val snapExercises = root.array("exercises").mapNotNull { it.asObject() }

                val keepDayIds = snapDays.mapNotNull { it.string("id") }.toSet()
                val keepBlockIds = snapBlocks.mapNotNull { it.string("id") }.toSet()
                val keepSlotIds = snapSlots.mapNotNull { it.string("id") }.toSet()

                // 清理 AI 新建的槽位 / 块 / 训练日（对历史 logged_sets 零影响）
                for (slot in planDao.allSlots()) {
                    if (slot.id !in keepSlotIds) planDao.deleteSlot(slot.id)
                }
                for (block in planDao.allBlocks()) {
                    if (block.id !in keepBlockIds) planDao.deleteBlock(block.id)
                }
                for (day in planDao.allDaysIncludingArchived()) {
                    if (day.id !in keepDayIds) planDao.deleteDay(day.id)
                }

                for (obj in snapExercises) {
                    val id = obj.string("id") ?: continue
                    if (planDao.exercise(id) != null) continue // 保留后续训练产生的最新负重与动作资料
                    planDao.upsertExercise(
                        ExerciseMasterEntity(
                            id = id,
                            name = obj.string("name") ?: "动作",
                            primaryMetric = runCatching { MetricType.valueOf(obj.string("primaryMetric") ?: "") }.getOrDefault(MetricType.WEIGHT_REPS),
                            laterality = runCatching { Laterality.valueOf(obj.string("laterality") ?: "") }.getOrDefault(Laterality.BILATERAL),
                            unitSuffix = obj.string("unitSuffix"),
                            latestWeightKg = obj.double("latestWeightKg"),
                            isArchived = obj.bool("isArchived") ?: false,
                            muscleGroup = obj.string("muscleGroup") ?: MuscleGroup.OTHER.name
                        )
                    )
                }
                for (obj in snapDays) {
                    val id = obj.string("id") ?: continue
                    planDao.upsertDay(
                        WorkoutDayEntity(
                            id = id,
                            title = obj.string("title") ?: "训练日",
                            subtitle = obj.string("subtitle") ?: "",
                            sortOrder = obj.int("sortOrder") ?: 0,
                            isArchived = obj.bool("isArchived") ?: false
                        )
                    )
                }
                for (obj in snapBlocks) {
                    val id = obj.string("id") ?: continue
                    planDao.upsertBlock(
                        WorkoutBlockEntity(
                            id = id,
                            dayId = obj.string("dayId") ?: continue,
                            blockType = runCatching { BlockType.valueOf(obj.string("blockType") ?: "") }.getOrDefault(BlockType.STRAIGHT),
                            targetRoundsMin = obj.int("targetRoundsMin") ?: 3,
                            targetRoundsMax = obj.int("targetRoundsMax") ?: 3,
                            restAfterRoundSec = obj.int("restAfterRoundSec") ?: 90,
                            sortOrder = obj.int("sortOrder") ?: 0
                        )
                    )
                }
                for (obj in snapSlots) {
                    val id = obj.string("id") ?: continue
                    planDao.upsertSlot(
                        BlockExerciseEntity(
                            id = id,
                            blockId = obj.string("blockId") ?: continue,
                            exerciseId = obj.string("exerciseId") ?: continue,
                            code = obj.string("code") ?: "1",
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
                    )
                }
                database.aiRevisionDao().markReverted(revision.id)
            }
            "已撤回 AI 修改并恢复原训练计划"
        }
    }

    private suspend fun findOrCreateExercise(
        planDao: com.suyi.fit.data.dao.WorkoutPlanDao,
        name: String,
        metric: MetricType,
        laterality: Laterality,
        muscleGroup: MuscleGroup,
        weightKg: Double?
    ): String {
        val clean = Invariants.normaliseName(name)
        val existing = planDao.allExercises().firstOrNull {
            it.name.equals(clean, ignoreCase = true) && it.primaryMetric == metric && it.laterality == laterality && !it.isArchived
        }
        if (existing != null) return existing.id
        val id = "ex_ai_${UUID.randomUUID().toString().take(8)}"
        planDao.insertExercise(
            ExerciseMasterEntity(
                id = id,
                name = clean,
                primaryMetric = metric,
                laterality = laterality,
                unitSuffix = if (laterality == Laterality.UNILATERAL) "/侧" else null,
                latestWeightKg = weightKg,
                muscleGroup = muscleGroup.name
            )
        )
        return id
    }

    private suspend fun templateStructure() = database.workoutPlanDao().let { dao ->
        exportTemplateSnapshot(dao.allDaysIncludingArchived(), dao.allBlocks(), dao.allSlots(), emptyList())
    }

    private fun exportTemplateSnapshot(
        days: List<WorkoutDayEntity>,
        blocks: List<WorkoutBlockEntity>,
        slots: List<BlockExerciseEntity>,
        exercises: List<ExerciseMasterEntity>
    ) = Json.obj(
            "days" to Json.arr(days.map { d ->
                Json.obj(
                    "id" to Json.str(d.id), "title" to Json.str(d.title),
                    "subtitle" to Json.str(d.subtitle), "sortOrder" to Json.int(d.sortOrder),
                    "isArchived" to Json.bool(d.isArchived)
                )
            }),
            "blocks" to Json.arr(blocks.map { b ->
                Json.obj(
                    "id" to Json.str(b.id), "dayId" to Json.str(b.dayId),
                    "blockType" to Json.str(b.blockType.name), "targetRoundsMin" to Json.int(b.targetRoundsMin),
                    "targetRoundsMax" to Json.int(b.targetRoundsMax), "restAfterRoundSec" to Json.int(b.restAfterRoundSec),
                    "sortOrder" to Json.int(b.sortOrder)
                )
            }),
            "slots" to Json.arr(slots.map { s ->
                Json.obj(
                    "id" to Json.str(s.id), "blockId" to Json.str(s.blockId),
                    "exerciseId" to Json.str(s.exerciseId), "code" to Json.str(s.code),
                    "targetWeightKg" to Json.num(s.targetWeightKg), "targetRepsMin" to Json.int(s.targetRepsMin),
                    "targetRepsMax" to Json.int(s.targetRepsMax), "clusterPattern" to Json.str(s.clusterPattern),
                    "intraSetRestSec" to Json.int(s.intraSetRestSec), "targetDurationSecMin" to Json.int(s.targetDurationSecMin),
                    "targetDurationSecMax" to Json.int(s.targetDurationSecMax), "targetDistanceMeters" to Json.num(s.targetDistanceMeters),
                    "cueText" to Json.str(s.cueText), "finalSetCueText" to Json.str(s.finalSetCueText),
                    "sortOrder" to Json.int(s.sortOrder)
                )
            }),
            "exercises" to Json.arr(exercises.map { e ->
                Json.obj(
                    "id" to Json.str(e.id), "name" to Json.str(e.name),
                    "primaryMetric" to Json.str(e.primaryMetric.name), "laterality" to Json.str(e.laterality.name),
                    "unitSuffix" to Json.str(e.unitSuffix), "latestWeightKg" to Json.num(e.latestWeightKg),
                    "isArchived" to Json.bool(e.isArchived), "muscleGroup" to Json.str(e.muscleGroup)
                )
            })
        )
}
