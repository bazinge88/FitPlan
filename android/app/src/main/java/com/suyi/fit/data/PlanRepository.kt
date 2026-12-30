package com.suyi.fit.data

import com.suyi.fit.data.dao.WorkoutPlanDao
import com.suyi.fit.data.entity.BlockExerciseEntity
import com.suyi.fit.data.entity.DayWithBlocks
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.data.entity.WorkoutBlockEntity
import com.suyi.fit.data.entity.WorkoutDayEntity
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.MuscleGroup
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.PlanSlot
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * 模板层读模型组装：Room 只做单层关系查询，树形结构在这里拼装。
 * 这样 DAO 保持可预测的 SQL，UI 拿到的是不可变领域模型。
 */
class PlanRepository(private val dao: WorkoutPlanDao) {

    fun observeDays(): Flow<List<PlanDay>> = combine(
        dao.observeDays(),
        dao.observeSlots(),
        dao.observeExercises()
    ) { days, slots, exercises ->
        assemble(days, slots, exercises.associateBy { it.id })
    }

    suspend fun day(dayId: String): PlanDay? {
        val dayWithBlocks = dao.dayWithBlocks(dayId) ?: return null
        val slots = dao.slotsForDay(dayId)
        val exercises = dao.exercisesForDay(dayId).associateBy { it.id }
        return assemble(
            listOf(dayWithBlocks),
            slots,
            exercises
        ).firstOrNull()
    }

    fun observeExercises(): Flow<List<ExerciseMasterEntity>> = dao.observeExercises()

    suspend fun exercise(exerciseId: String): ExerciseMasterEntity? = dao.exercise(exerciseId)

    suspend fun updateSlotWeight(slotId: String, weightKg: Double?) = dao.updateSlotWeight(slotId, weightKg)

    suspend fun updateSlot(slot: BlockExerciseEntity) = dao.updateSlot(slot)

    suspend fun updateBlockRounds(blockId: String, min: Int, max: Int) = dao.updateBlockRounds(blockId, min, max)

    suspend fun addExercise(exercise: ExerciseMasterEntity) = dao.insertExercise(exercise)

    suspend fun latestWeight(exerciseId: String): Double? = dao.exercise(exerciseId)?.latestWeightKg

    // ---- 训练日管理（全在模板层，零影响历史快照） ----

    suspend fun createDay(title: String, subtitle: String): String {
        val active = dao.allDays().map { it.day }
        val nextOrder = (active.maxOfOrNull { it.sortOrder } ?: 0) + 1
        val suffix = UUID.randomUUID().toString().take(8)
        val dayId = "v2_day_custom_$suffix"
        dao.insertDay(
            WorkoutDayEntity(
                id = dayId,
                title = Invariants.normaliseName(title).ifBlank { "训练日 $nextOrder" },
                subtitle = subtitle.trim().take(60),
                sortOrder = nextOrder,
                isArchived = false
            )
        )
        // 附带一个默认独立组块，便于用户直接往里加动作
        dao.insertBlocks(
            listOf(
                WorkoutBlockEntity(
                    id = "${dayId}_block_1",
                    dayId = dayId,
                    blockType = BlockType.STRAIGHT,
                    targetRoundsMin = 3,
                    targetRoundsMax = 3,
                    restAfterRoundSec = 90,
                    sortOrder = 1
                )
            )
        )
        return dayId
    }

    suspend fun updateDayMeta(dayId: String, title: String, subtitle: String) {
        val cleanTitle = Invariants.normaliseName(title).ifBlank { return }
        dao.updateDayMeta(dayId, cleanTitle, subtitle.trim().take(60))
    }

    suspend fun moveDay(dayId: String, delta: Int) {
        val days = dao.allDays().map { it.day }.sortedBy { it.sortOrder }
        val index = days.indexOfFirst { it.id == dayId }
        val target = index + delta
        if (index < 0 || target !in days.indices) return
        val a = days[index]
        val b = days[target]
        dao.updateDaySortOrder(a.id, b.sortOrder)
        dao.updateDaySortOrder(b.id, a.sortOrder)
    }

    suspend fun archiveDay(dayId: String): Boolean {
        val active = dao.allDays()
        if (active.size <= 1) return false
        dao.archiveDay(dayId)
        return true
    }

    // ---- 动作块管理 ----

    suspend fun addBlock(
        dayId: String,
        type: BlockType = BlockType.STRAIGHT,
        roundsMin: Int = 3,
        roundsMax: Int = 3,
        restSec: Int = 90
    ): String {
        val existing = dao.blocksForDay(dayId).map { it.block }
        val nextOrder = (existing.maxOfOrNull { it.sortOrder } ?: 0) + 1
        val blockId = "${dayId}_block_${UUID.randomUUID().toString().take(8)}"
        val safeMin = roundsMin.coerceIn(1, Invariants.MAX_ROUNDS)
        val safeMax = roundsMax.coerceIn(safeMin, Invariants.MAX_ROUNDS)
        dao.insertBlocks(
            listOf(
                WorkoutBlockEntity(
                    id = blockId,
                    dayId = dayId,
                    blockType = type,
                    targetRoundsMin = safeMin,
                    targetRoundsMax = safeMax,
                    restAfterRoundSec = restSec.coerceIn(15, 300),
                    sortOrder = nextOrder
                )
            )
        )
        return blockId
    }

    suspend fun updateBlockConfig(
        blockId: String,
        type: BlockType,
        roundsMin: Int,
        roundsMax: Int,
        restSec: Int
    ) {
        val block = dao.block(blockId) ?: return
        val safeMin = roundsMin.coerceIn(1, Invariants.MAX_ROUNDS)
        val safeMax = roundsMax.coerceIn(safeMin, Invariants.MAX_ROUNDS)
        dao.updateBlock(
            block.copy(
                blockType = type,
                targetRoundsMin = safeMin,
                targetRoundsMax = safeMax,
                restAfterRoundSec = restSec.coerceIn(15, 300)
            )
        )
    }

    suspend fun moveBlock(dayId: String, blockId: String, delta: Int) {
        val blocks = dao.blocksForDay(dayId).map { it.block }.sortedBy { it.sortOrder }
        val index = blocks.indexOfFirst { it.id == blockId }
        val target = index + delta
        if (index < 0 || target !in blocks.indices) return
        val a = blocks[index]
        val b = blocks[target]
        dao.updateBlockSortOrder(a.id, b.sortOrder)
        dao.updateBlockSortOrder(b.id, a.sortOrder)
    }

    suspend fun deleteBlock(blockId: String) = dao.deleteBlock(blockId)

    /** 将本次训练调整后的块顺序与目标轮数同步保存到模板（不改变历史快照）。 */
    suspend fun syncSessionLayoutToTemplate(dayId: String, blocks: List<PlanBlock>) {
        val existing = dao.blocksForDay(dayId).map { it.block }.associateBy { it.id }
        blocks.forEachIndexed { index, block ->
            val entity = existing[block.id] ?: return@forEachIndexed
            val safeMin = block.roundsMin.coerceIn(1, Invariants.MAX_ROUNDS)
            val safeMax = block.roundsMax.coerceIn(safeMin, Invariants.MAX_ROUNDS)
            dao.updateBlock(
                entity.copy(
                    targetRoundsMin = safeMin,
                    targetRoundsMax = safeMax,
                    sortOrder = index + 1
                )
            )
        }
    }

    // ---- 槽位管理 ----

    suspend fun deleteSlot(slotId: String) = dao.deleteSlot(slotId)

    /** 复用动作主档：避免同一动作重复建档导致历史趋势曲线分裂。 */
    suspend fun addSlotFromMaster(blockId: String, exerciseId: String, targetWeightKg: Double? = null) {
        val block = dao.block(blockId) ?: return
        val master = dao.exercise(exerciseId) ?: return
        val existing = dao.slotsForBlock(blockId)
        val suffix = UUID.randomUUID().toString().take(8)
        val prefix = existing.firstOrNull()?.code?.take(1)?.uppercase() ?: ('A' + (block.sortOrder - 1).coerceIn(0, 25)).toString()
        val weight = targetWeightKg ?: master.latestWeightKg
        dao.insertSlots(
            listOf(
                BlockExerciseEntity(
                    id = "${blockId}_slot_$suffix",
                    blockId = blockId,
                    exerciseId = master.id,
                    code = prefix + (existing.size + 1),
                    targetWeightKg = weight,
                    targetRepsMin = if (master.primaryMetric == MetricType.WEIGHT_REPS) 8 else null,
                    targetRepsMax = if (master.primaryMetric == MetricType.WEIGHT_REPS) 8 else null,
                    targetDurationSecMin = if (master.primaryMetric == MetricType.ISOMETRIC_SEC) 30 else null,
                    targetDurationSecMax = if (master.primaryMetric == MetricType.ISOMETRIC_SEC) 30 else null,
                    targetDistanceMeters = if (master.primaryMetric == MetricType.DISTANCE_M) 30.0 else null,
                    sortOrder = (existing.maxOfOrNull { it.sortOrder } ?: 0) + 1
                )
            )
        )
    }

    /** 模板编辑：新增自定义动作，只动模板层，历史快照零影响。 */
    suspend fun addCustomSlot(
        blockId: String,
        name: String,
        metric: MetricType,
        weightKg: Double?,
        laterality: Laterality = Laterality.BILATERAL,
        muscleGroup: String = MuscleGroup.OTHER.name
    ) {
        val block = dao.block(blockId) ?: return
        val existing = dao.slotsForBlock(blockId)
        val suffix = UUID.randomUUID().toString().take(8)
        val exerciseId = "ex_custom_" + suffix
        val prefix = existing.firstOrNull()?.code?.take(1)?.uppercase() ?: ('A' + (block.sortOrder - 1).coerceIn(0, 25)).toString()
        dao.insertExercise(
            ExerciseMasterEntity(
                id = exerciseId,
                name = Invariants.normaliseName(name).ifBlank { "自定义动作" },
                primaryMetric = metric,
                laterality = laterality,
                unitSuffix = if (laterality == Laterality.UNILATERAL) "/侧" else null,
                latestWeightKg = weightKg,
                muscleGroup = muscleGroup
            )
        )
        dao.insertSlots(
            listOf(
                BlockExerciseEntity(
                    id = blockId + "_custom_" + suffix,
                    blockId = blockId,
                    exerciseId = exerciseId,
                    code = prefix + (existing.size + 1),
                    targetWeightKg = weightKg,
                    targetRepsMin = if (metric == MetricType.WEIGHT_REPS) 8 else null,
                    targetRepsMax = if (metric == MetricType.WEIGHT_REPS) 8 else null,
                    targetDurationSecMin = if (metric == MetricType.ISOMETRIC_SEC) 30 else null,
                    targetDurationSecMax = if (metric == MetricType.ISOMETRIC_SEC) 30 else null,
                    targetDistanceMeters = if (metric == MetricType.DISTANCE_M) 30.0 else null,
                    sortOrder = (existing.maxOfOrNull { it.sortOrder } ?: 0) + 1
                )
            )
        )
    }

    /** 完整编辑槽位及其主档元数据：仅更新模板层，不污染历史快照。 */
    suspend fun updateSlotDetails(
        slotId: String,
        name: String,
        metric: MetricType,
        laterality: Laterality,
        targetWeightKg: Double?,
        repsMin: Int?,
        repsMax: Int?,
        clusterPattern: String?,
        intraRestSec: Int?,
        durationMin: Int?,
        durationMax: Int?,
        distanceMeters: Double?,
        cueText: String?,
        finalCueText: String?
    ) {
        val slot = dao.slot(slotId) ?: return
        val master = dao.exercise(slot.exerciseId) ?: return
        val cleanName = Invariants.normaliseName(name).ifBlank { master.name }
        val cleanCluster = clusterPattern?.trim()?.takeIf { pattern ->
            pattern.split("+").mapNotNull { it.trim().toIntOrNull() }.size >= 2
        }
        dao.updateExercise(
            master.copy(
                name = cleanName,
                primaryMetric = metric,
                laterality = laterality,
                unitSuffix = if (laterality == Laterality.UNILATERAL) "/侧" else null
            )
        )
        dao.updateSlot(
            slot.copy(
                targetWeightKg = Invariants.clampWeightKg(targetWeightKg),
                targetRepsMin = Invariants.clampReps(repsMin),
                targetRepsMax = Invariants.clampReps(repsMax)?.let { maxR ->
                    Invariants.clampReps(repsMin)?.let { minR -> maxOf(minR, maxR) } ?: maxR
                },
                clusterPattern = if (metric == MetricType.WEIGHT_REPS) cleanCluster else null,
                intraSetRestSec = if (cleanCluster != null) (intraRestSec ?: 15).coerceIn(5, 90) else null,
                targetDurationSecMin = Invariants.clampDurationSec(durationMin),
                targetDurationSecMax = Invariants.clampDurationSec(durationMax),
                targetDistanceMeters = Invariants.clampDistanceMeters(distanceMeters),
                cueText = cueText?.trim()?.take(Invariants.MAX_CUE_LENGTH)?.ifBlank { null },
                finalSetCueText = finalCueText?.trim()?.take(Invariants.MAX_CUE_LENGTH)?.ifBlank { null }
            )
        )
    }

    private fun assemble(
        days: List<DayWithBlocks>,
        slots: List<BlockExerciseEntity>,
        exercises: Map<String, ExerciseMasterEntity>
    ): List<PlanDay> {
        val slotsByBlock = slots.groupBy { it.blockId }
        return days
            .sortedBy { it.day.sortOrder }
            .map { dayWithBlocks ->
                val day = dayWithBlocks.day
                val blocks = dayWithBlocks.blocks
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
                                        finalCueText = slot.finalSetCueText,
                                        muscleGroup = master.muscleGroup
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
