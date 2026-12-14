package com.suyi.fit.data

import com.suyi.fit.data.dao.WorkoutPlanDao
import com.suyi.fit.data.entity.BlockExerciseEntity
import com.suyi.fit.data.entity.DayWithBlocks
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.data.entity.WorkoutBlockEntity
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.PlanSlot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * 模板层读模型组装：Room 只做单层关系查询，树形结构在这里拼装。
 * 这样 DAO 保持可预测的 SQL，UI 拿到的是不可变领域模型。
 */
class PlanRepository(private val dao: WorkoutPlanDao) {

    fun observeDays(): Flow<List<PlanDay>> = combine(
        dao.observeDays(),
        dao.observeBlocks(),
        dao.observeSlots(),
        dao.observeExercises()
    ) { days, blocks, slots, exercises ->
        val blocksByDay = blocks.groupBy { it.dayId }
        assemble(days, blocksByDay, slots, exercises.associateBy { it.id })
    }

    suspend fun day(dayId: String): PlanDay? {
        val dayWithBlocks = dao.dayWithBlocks(dayId) ?: return null
        val blocks = dao.blocksForDay(dayId).map { it.block }
        val slots = dao.slotsForDay(dayId)
        val exercises = slots.mapNotNull { dao.exercise(it.exerciseId) }.associateBy { it.id }
        return assemble(
            listOf(dayWithBlocks),
            mapOf(dayId to blocks),
            slots,
            exercises
        ).firstOrNull()
    }

    suspend fun exercise(exerciseId: String): ExerciseMasterEntity? = dao.exercise(exerciseId)

    suspend fun updateSlotWeight(slotId: String, weightKg: Double?) = dao.updateSlotWeight(slotId, weightKg)

    suspend fun updateSlot(slot: BlockExerciseEntity) = dao.updateSlot(slot)

    suspend fun updateBlockRounds(blockId: String, min: Int, max: Int) = dao.updateBlockRounds(blockId, min, max)

    suspend fun addExercise(exercise: ExerciseMasterEntity) = dao.insertExercise(exercise)

    suspend fun latestWeight(exerciseId: String): Double? = dao.exercise(exerciseId)?.latestWeightKg

    /** 模板编辑：新增自定义动作，只动模板层，历史快照零影响。 */
    suspend fun addCustomSlot(blockId: String, name: String, metric: MetricType, weightKg: Double?) {
        val block = dao.block(blockId) ?: return
        val existing = dao.slotsForBlock(blockId)
        val suffix = java.util.UUID.randomUUID().toString().take(8)
        val exerciseId = "ex_custom_" + suffix
        dao.insertExercise(
            ExerciseMasterEntity(
                id = exerciseId,
                name = Invariants.normaliseName(name).ifBlank { "自定义动作" },
                primaryMetric = metric,
                laterality = Laterality.BILATERAL,
                unitSuffix = null,
                latestWeightKg = weightKg
            )
        )
        dao.insertSlots(
            listOf(
                BlockExerciseEntity(
                    id = blockId + "_custom_" + suffix,
                    blockId = blockId,
                    exerciseId = exerciseId,
                    code = "C" + (existing.size + 1),
                    targetWeightKg = weightKg,
                    targetRepsMin = 8,
                    targetRepsMax = 8,
                    targetDurationSecMin = if (metric == MetricType.ISOMETRIC_SEC) 30 else null,
                    targetDurationSecMax = if (metric == MetricType.ISOMETRIC_SEC) 30 else null,
                    targetDistanceMeters = if (metric == MetricType.DISTANCE_M) 30.0 else null,
                    sortOrder = existing.size + 1
                )
            )
        )
    }

    private fun assemble(
        days: List<DayWithBlocks>,
        blocksByDay: Map<String, List<WorkoutBlockEntity>>,
        slots: List<BlockExerciseEntity>,
        exercises: Map<String, ExerciseMasterEntity>
    ): List<PlanDay> {
        val slotsByBlock = slots.groupBy { it.blockId }
        return days
            .sortedBy { it.day.sortOrder }
            .map { dayWithBlocks ->
                val day = dayWithBlocks.day
                val blocks = (blocksByDay[day.id] ?: dayWithBlocks.blocks)
                    .sortedBy { it.sortOrder }
                    .map { block ->
                        PlanBlock(
                            id = block.id,
                            type = block.blockType,
                            roundsMin = block.targetRoundsMin,
                            roundsMax = block.targetRoundsMax,
                            restAfterRoundSec = block.restAfterRoundSec,
                            slots = (slotsByBlock[block.id] ?: emptyList())
                                .sortedBy { it.sortOrder }
                                .mapNotNull { slot ->
                                    val master = exercises[slot.exerciseId] ?: return@mapNotNull null
                                    PlanSlot(
                                        id = slot.id,
                                        code = slot.code,
                                        exerciseId = master.id,
                                        name = master.name,
                                        metric = master.primaryMetric,
                                        laterality = master.laterality,
                                        unitSuffix = master.unitSuffix,
                                        targetWeightKg = slot.targetWeightKg,
                                        latestWeightKg = master.latestWeightKg,
                                        repsMin = slot.targetRepsMin,
                                        repsMax = slot.targetRepsMax,
                                        clusterPattern = slot.clusterPattern,
                                        intraRestSec = slot.intraSetRestSec,
                                        durationMin = slot.targetDurationSecMin,
                                        durationMax = slot.targetDurationSecMax,
                                        distanceMeters = slot.targetDistanceMeters,
                                        cueText = slot.cueText,
                                        finalCueText = slot.finalSetCueText
                                    )
                                }
                        )
                    }
                PlanDay(
                    id = day.id,
                    title = day.title,
                    subtitle = day.subtitle,
                    sortOrder = day.sortOrder,
                    blocks = blocks
                )
            }
    }
}
