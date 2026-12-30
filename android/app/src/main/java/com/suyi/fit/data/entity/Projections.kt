package com.suyi.fit.data.entity

import androidx.room.Embedded
import androidx.room.Relation

/** 训练日 + 其全部动作块（单层关系，槽位与动作主档由 Repository 组装）。 */
data class DayWithBlocks(
    @Embedded val day: WorkoutDayEntity,
    @Relation(parentColumn = "id", entityColumn = "day_id")
    val blocks: List<WorkoutBlockEntity>
)

/** 动作块 + 其全部槽位。 */
data class BlockWithSlots(
    @Embedded val block: WorkoutBlockEntity,
    @Relation(parentColumn = "id", entityColumn = "block_id")
    val slots: List<BlockExerciseEntity>
)

/** 会话 + 其全部不可变组明细。 */
data class SessionWithSets(
    @Embedded val session: WorkoutSessionEntity,
    @Relation(parentColumn = "id", entityColumn = "session_id")
    val sets: List<LoggedSetEntity>
)
