package com.suyi.fit.data.seed

import androidx.room.withTransaction
import com.suyi.fit.data.FitDatabase

/**
 * 幂等预置：单事务写入 4 天计划。全部 IGNORE，重复执行不会产生脏数据，
 * 也永远不会覆盖用户后续对重量/组数的修改。
 */
class V2DatabaseSeeder(private val database: FitDatabase) {

    suspend fun seedIfNeeded(): Boolean = database.withTransaction {
        val plan = database.workoutPlanDao()
        plan.insertExercises(SeedPlan.exercises())
        SeedPlan.days().forEach { plan.insertDay(it) }
        plan.insertBlocks(SeedPlan.blocks())
        plan.insertSlots(SeedPlan.slots())
        true
    }
}
