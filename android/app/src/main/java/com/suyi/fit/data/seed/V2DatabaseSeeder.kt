package com.suyi.fit.data.seed

import androidx.room.withTransaction
import com.suyi.fit.data.FitDatabase

/**
 * 幂等预置与平滑模板迁移：
 * 1. 空库：单事务写入 4 天 / 14 块 / 22 槽 / 27 动作（含 5 个已归档旧动作）。
 * 2. 旧版内置模板升级：仅替换旧版内置块/槽、新增 7 个动作并将 5 个旧动作标记为 isArchived = true，
 *    绝不删除历史训练记录、自定义训练日或现有保留动作的 latestWeightKg。
 * 3. 已完成迁移或用户主动删改后重复执行返回 false，永不复活用户删除的内容。
 */
class V2DatabaseSeeder(private val database: FitDatabase) {

    suspend fun seedIfNeeded(): Boolean = database.withTransaction {
        val plan = database.workoutPlanDao()
        if (plan.dayCount() == 0) {
            plan.insertExercises(SeedPlan.exercises())
            SeedPlan.days().forEach { plan.insertDay(it) }
            plan.insertBlocks(SeedPlan.blocks())
            plan.insertSlots(SeedPlan.slots())
            return@withTransaction true
        }

        val blockIds = plan.allBlocks().map { it.id }.toSet()
        val slots = plan.allSlots()
        val hasNewMarker = SeedPlan.NEW_TEMPLATE_BLOCK_IDS.any { it in blockIds } ||
            slots.any { it.exerciseId in SeedPlan.NEW_EXERCISE_IDS }
        val legacyBlockIdSet = SeedPlan.LEGACY_BLOCK_IDS.toSet()
        val archivedIdSet = SeedPlan.ARCHIVED_EXERCISE_IDS.toSet()
        val hasLegacyMarker = SeedPlan.LEGACY_ONLY_BLOCK_IDS.any { it in blockIds } ||
            slots.any { it.blockId in legacyBlockIdSet && it.exerciseId in archivedIdSet }

        if (hasNewMarker || !hasLegacyMarker) return@withTransaction false

        plan.insertExercises(SeedPlan.exercises())
        plan.archiveExercises(SeedPlan.ARCHIVED_EXERCISE_IDS)

        val existingDayIds = plan.allDaysIncludingArchived().map { it.id }.toSet()
        for (day in SeedPlan.days()) {
            if (day.id in existingDayIds) {
                plan.updateDayMeta(day.id, day.title, day.subtitle)
            }
        }

        plan.deleteBlocks(SeedPlan.LEGACY_BLOCK_IDS)
        plan.insertBlocks(SeedPlan.blocks().filter { it.dayId in existingDayIds })
        val validBlockIds = plan.allBlocks().map { it.id }.toSet()
        plan.insertSlots(SeedPlan.slots().filter { it.blockId in validBlockIds })
        true
    }
}
