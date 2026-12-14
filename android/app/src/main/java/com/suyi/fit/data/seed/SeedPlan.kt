package com.suyi.fit.data.seed

import com.suyi.fit.data.entity.BlockExerciseEntity
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.data.entity.WorkoutBlockEntity
import com.suyi.fit.data.entity.WorkoutDayEntity
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType

/**
 * v2 内置 4 天多态计划。全部使用确定性主键（v2_day_* / ex_*），
 * 配合 OnConflictStrategy.IGNORE 实现幂等注入，永不覆盖用户修改。
 */
object SeedPlan {

    private data class SlotSpec(
        val code: String,
        val exerciseId: String,
        val name: String,
        val metric: MetricType,
        val laterality: Laterality,
        val unitSuffix: String? = null,
        val targetWeightKg: Double? = null,
        val repsMin: Int? = null,
        val repsMax: Int? = null,
        val clusterPattern: String? = null,
        val intraRestSec: Int? = null,
        val durationMin: Int? = null,
        val durationMax: Int? = null,
        val distanceMeters: Double? = null,
        val cue: String? = null,
        val finalCue: String? = null
    )

    private data class BlockSpec(
        val id: String,
        val type: BlockType,
        val roundsMin: Int,
        val roundsMax: Int,
        val restSec: Int,
        val slots: List<SlotSpec>
    )

    private data class DaySpec(
        val id: String,
        val title: String,
        val subtitle: String,
        val blocks: List<BlockSpec>
    )

    private val days = listOf(
        DaySpec(
            id = "v2_day_1",
            title = "上肢 A",
            subtitle = "高效三连组 + 超级组",
            blocks = listOf(
                BlockSpec(
                    id = "v2_day_1_block_a",
                    type = BlockType.TRISET,
                    roundsMin = 3,
                    roundsMax = 4,
                    restSec = 90,
                    slots = listOf(
                        SlotSpec(
                            code = "A1", exerciseId = "ex_kneeling_shoulder_circle", name = "跪姿肩环绕",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
                            unitSuffix = "/边", targetWeightKg = 10.0, repsMin = 6, repsMax = 6
                        ),
                        SlotSpec(
                            code = "A2", exerciseId = "ex_incline_db_press", name = "上斜哑铃卧推",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
                            targetWeightKg = 10.0, repsMin = 8, repsMax = 8,
                            finalCue = "末轮底端等长 15-20 秒"
                        ),
                        SlotSpec(
                            code = "A3", exerciseId = "ex_single_arm_db_row_bench", name = "手扶凳单臂哑铃划船",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
                            unitSuffix = "/侧", targetWeightKg = 15.0, repsMin = 8, repsMax = 8
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_1_block_b",
                    type = BlockType.SUPERSET,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 90,
                    slots = listOf(
                        SlotSpec(
                            code = "B1", exerciseId = "ex_single_arm_landmine_press", name = "单臂地雷管推举",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
                            unitSuffix = "/侧", targetWeightKg = null, repsMin = 10, repsMax = 12
                        ),
                        SlotSpec(
                            code = "B2", exerciseId = "ex_chin_up_isometric_hold", name = "引体屈臂悬垂",
                            metric = MetricType.ISOMETRIC_SEC, laterality = Laterality.BILATERAL,
                            targetWeightKg = null, durationMin = 20, durationMax = 40
                        )
                    )
                )
            )
        ),
        DaySpec(
            id = "v2_day_2",
            title = "下肢 A",
            subtitle = "爆发群聚 + 深蹲群聚 + 常规辅助",
            blocks = listOf(
                BlockSpec(
                    id = "v2_day_2_block_1",
                    type = BlockType.STRAIGHT,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 90,
                    slots = listOf(
                        SlotSpec(
                            code = "1", exerciseId = "ex_plate_power_clean", name = "杠铃片爆发翻举",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
                            unitSuffix = "/侧", targetWeightKg = 10.0, repsMin = 3, repsMax = 3,
                            clusterPattern = "3+3", intraRestSec = 15,
                            cue = "组内停 15 秒，保证每次最快速度"
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_2_block_2",
                    type = BlockType.STRAIGHT,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 120,
                    slots = listOf(
                        SlotSpec(
                            code = "2", exerciseId = "ex_heel_elevated_squat", name = "垫高脚跟深蹲",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
                            targetWeightKg = 20.0, repsMin = 5, repsMax = 5,
                            clusterPattern = "5+5", intraRestSec = 15,
                            cue = "中间放架休 15-20 秒，严控慢放全幅度"
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_2_block_3",
                    type = BlockType.STRAIGHT,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 90,
                    slots = listOf(
                        SlotSpec(
                            code = "3", exerciseId = "ex_db_rdl", name = "哑铃罗马尼亚硬拉",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
                            targetWeightKg = 25.0, repsMin = 8, repsMax = 8, cue = "底端停 3 秒"
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_2_block_4",
                    type = BlockType.STRAIGHT,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 90,
                    slots = listOf(
                        SlotSpec(
                            code = "4", exerciseId = "ex_bulgarian_split_squat", name = "保加利亚分腿蹲",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
                            unitSuffix = "/侧", targetWeightKg = 20.0, repsMin = 10, repsMax = 10,
                            finalCue = "末组底端等长 15-20 秒"
                        )
                    )
                )
            )
        ),
        DaySpec(
            id = "v2_day_3",
            title = "上肢 B",
            subtitle = "制动开场 + 群聚推拉 + 三连组",
            blocks = listOf(
                BlockSpec(
                    id = "v2_day_3_block_1",
                    type = BlockType.STRAIGHT,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 60,
                    slots = listOf(
                        SlotSpec(
                            code = "1", exerciseId = "ex_kneeling_shoulder_brake", name = "跪姿上肢推举制动",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
                            targetWeightKg = 5.0, repsMin = 8, repsMax = 8,
                            cue = "5kg片独立先做，唤醒神经与肩关节"
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_3_block_a",
                    type = BlockType.SUPERSET,
                    roundsMin = 3,
                    roundsMax = 4,
                    restSec = 90,
                    slots = listOf(
                        SlotSpec(
                            code = "A1", exerciseId = "ex_standing_bb_ohp", name = "站姿杠铃实力推",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
                            targetWeightKg = 30.0, repsMin = 4, repsMax = 4,
                            clusterPattern = "4+4", intraRestSec = 15,
                            cue = "底端停 1 秒，中间放架休 15-20 秒防塌腰"
                        ),
                        SlotSpec(
                            code = "A2", exerciseId = "ex_single_arm_cable_pulldown", name = "单臂绳索高位下拉",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
                            unitSuffix = "/侧", targetWeightKg = null, repsMin = 10, repsMax = 12,
                            cue = "两端各停 2 秒"
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_3_block_b",
                    type = BlockType.TRISET,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 90,
                    slots = listOf(
                        SlotSpec(
                            code = "B1", exerciseId = "ex_elevated_pushup_isometric", name = "垫高俯卧撑底端等长",
                            metric = MetricType.ISOMETRIC_SEC, laterality = Laterality.BILATERAL,
                            targetWeightKg = null, durationMin = 30, durationMax = 30
                        ),
                        SlotSpec(
                            code = "B2", exerciseId = "ex_wide_chest_supported_row", name = "宽距胸托器械划船",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
                            targetWeightKg = null, repsMin = 10, repsMax = 12
                        ),
                        SlotSpec(
                            code = "B3", exerciseId = "ex_half_kneeling_hay_bale_rotation", name = "半跪姿捆草核心旋转",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
                            unitSuffix = "/侧", targetWeightKg = null, repsMin = 8, repsMax = 10,
                            cue = "轻重量控制核心旋转"
                        )
                    )
                )
            )
        ),
        DaySpec(
            id = "v2_day_4",
            title = "下肢 B",
            subtitle = "爆发群聚 + 硬拉群聚 + 常规辅助",
            blocks = listOf(
                BlockSpec(
                    id = "v2_day_4_block_1",
                    type = BlockType.STRAIGHT,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 90,
                    slots = listOf(
                        SlotSpec(
                            code = "1", exerciseId = "ex_db_single_arm_snatch", name = "哑铃单臂爆发抓举",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
                            unitSuffix = "/侧", targetWeightKg = 10.0, repsMin = 3, repsMax = 3,
                            clusterPattern = "3+3", intraRestSec = 15,
                            cue = "组内停 15 秒，专注伸髋爆发流畅度"
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_4_block_2",
                    type = BlockType.STRAIGHT,
                    roundsMin = 4,
                    roundsMax = 4,
                    restSec = 150,
                    slots = listOf(
                        SlotSpec(
                            code = "2", exerciseId = "ex_hex_bar_deadlift_low", name = "六角杠铃硬拉（低握把）",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
                            targetWeightKg = 50.0, repsMin = 4, repsMax = 4,
                            clusterPattern = "4+4", intraRestSec = 15,
                            cue = "中间落地松手休 15-20 秒，慢放轻触不圆背"
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_4_block_3",
                    type = BlockType.STRAIGHT,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 90,
                    slots = listOf(
                        SlotSpec(
                            code = "3", exerciseId = "ex_single_leg_rdl_b_stance", name = "B站姿单腿硬拉",
                            metric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
                            unitSuffix = "/侧", targetWeightKg = null, repsMin = 10, repsMax = 12
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_4_block_4",
                    type = BlockType.SUPERSET,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 90,
                    slots = listOf(
                        SlotSpec(
                            code = "4A", exerciseId = "ex_copenhagen_plank", name = "哥本哈根侧桥",
                            metric = MetricType.ISOMETRIC_SEC, laterality = Laterality.UNILATERAL,
                            unitSuffix = "/侧", targetWeightKg = null, durationMin = 25, durationMax = 25
                        ),
                        SlotSpec(
                            code = "4B", exerciseId = "ex_single_arm_farmer_carry", name = "单手农夫行走",
                            metric = MetricType.DISTANCE_M, laterality = Laterality.UNILATERAL,
                            unitSuffix = "/侧", targetWeightKg = null, distanceMeters = 30.0
                        )
                    )
                )
            )
        )
    )

    fun days(): List<WorkoutDayEntity> = days.mapIndexed { index, spec ->
        WorkoutDayEntity(
            id = spec.id,
            title = spec.title,
            subtitle = spec.subtitle,
            sortOrder = index + 1
        )
    }

    fun blocks(): List<WorkoutBlockEntity> = days.flatMap { day ->
        day.blocks.mapIndexed { index, block ->
            WorkoutBlockEntity(
                id = block.id,
                dayId = day.id,
                blockType = block.type,
                targetRoundsMin = block.roundsMin,
                targetRoundsMax = block.roundsMax,
                restAfterRoundSec = block.restSec,
                sortOrder = index + 1
            )
        }
    }

    fun exercises(): List<ExerciseMasterEntity> {
        val seen = LinkedHashMap<String, ExerciseMasterEntity>()
        for (day in days) {
            for (block in day.blocks) {
                for (slot in block.slots) {
                    seen.getOrPut(slot.exerciseId) {
                        ExerciseMasterEntity(
                            id = slot.exerciseId,
                            name = slot.name,
                            primaryMetric = slot.metric,
                            laterality = slot.laterality,
                            unitSuffix = slot.unitSuffix,
                            latestWeightKg = slot.targetWeightKg
                        )
                    }
                }
            }
        }
        return seen.values.toList()
    }

    fun slots(): List<BlockExerciseEntity> = days.flatMap { day ->
        day.blocks.flatMap { block ->
            block.slots.mapIndexed { index, slot ->
                BlockExerciseEntity(
                    id = block.id + "_" + slot.code,
                    blockId = block.id,
                    exerciseId = slot.exerciseId,
                    code = slot.code,
                    targetWeightKg = slot.targetWeightKg,
                    targetRepsMin = slot.repsMin,
                    targetRepsMax = slot.repsMax,
                    clusterPattern = slot.clusterPattern,
                    intraSetRestSec = slot.intraRestSec,
                    targetDurationSecMin = slot.durationMin,
                    targetDurationSecMax = slot.durationMax,
                    targetDistanceMeters = slot.distanceMeters,
                    cueText = slot.cue,
                    finalSetCueText = slot.finalCue,
                    sortOrder = index + 1
                )
            }
        }
    }

    /** Phase 6 验收：缺省负重动作应为 9 处。 */
    const val EXPECTED_NULL_WEIGHT_SLOTS = 9
}
