package com.suyi.fit.data.seed

import com.suyi.fit.data.entity.BlockExerciseEntity
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.data.entity.WorkoutBlockEntity
import com.suyi.fit.data.entity.WorkoutDayEntity
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.MuscleGroup

/**
 * 内置 4 天多态计划（4 days / 14 blocks / 22 slots / 27 exercises，含 5 个已归档旧动作）。
 * 全部使用确定性主键（v2_day_* / ex_*），配合 OnConflictStrategy.IGNORE 与平滑迁移逻辑，
 * 绝不覆盖用户修改或破坏历史记录外键引用。
 */
object SeedPlan {
    // Public starter values. Set the working weight in the editor before training.
    private const val INITIAL_WEIGHT_KG = 0.0

    private data class SlotSpec(
        val code: String,
        val exerciseId: String,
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

    private val exerciseMasterList: List<ExerciseMasterEntity> = listOf(
        ExerciseMasterEntity(
            id = "ex_bb_bent_over_row", name = "俯身杠铃划船",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "BACK"
        ),
        ExerciseMasterEntity(
            id = "ex_bulgarian_split_squat", name = "保加利亚分腿蹲",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
            unitSuffix = "/侧", latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "LEGS"
        ),
        ExerciseMasterEntity(
            id = "ex_chin_up_isometric_hold", name = "引体屈臂悬垂",
            primaryMetric = MetricType.ISOMETRIC_SEC, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "BACK"
        ),
        ExerciseMasterEntity(
            id = "ex_copenhagen_plank", name = "哥本哈根侧桥",
            primaryMetric = MetricType.ISOMETRIC_SEC, laterality = Laterality.UNILATERAL,
            unitSuffix = "/侧", latestWeightKg = null, isArchived = false, muscleGroup = "CORE"
        ),
        ExerciseMasterEntity(
            id = "ex_db_lateral_raise", name = "哑铃侧平举",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "SHOULDERS"
        ),
        ExerciseMasterEntity(
            id = "ex_db_pullover", name = "仰卧哑铃直臂拉举",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "BACK"
        ),
        ExerciseMasterEntity(
            id = "ex_db_rdl", name = "哑铃罗马尼亚硬拉",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "LEGS"
        ),
        ExerciseMasterEntity(
            id = "ex_db_single_arm_snatch", name = "哑铃单臂爆发抓举",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
            unitSuffix = "/侧", latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "FULL_BODY"
        ),
        ExerciseMasterEntity(
            id = "ex_elevated_pushup_isometric", name = "垫高俯卧撑底端等长",
            primaryMetric = MetricType.ISOMETRIC_SEC, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "CHEST"
        ),
        ExerciseMasterEntity(
            id = "ex_flat_bb_bench_press", name = "平板杠铃卧推",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "CHEST"
        ),
        ExerciseMasterEntity(
            id = "ex_goblet_pause_squat", name = "高脚杯底端停顿深蹲",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "LEGS"
        ),
        ExerciseMasterEntity(
            id = "ex_goblet_reverse_lunge", name = "高脚杯后撤弓箭步",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
            unitSuffix = "/侧", latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "LEGS"
        ),
        ExerciseMasterEntity(
            id = "ex_half_kneeling_hay_bale_rotation", name = "半跪姿捆草核心旋转",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
            unitSuffix = "/侧", latestWeightKg = INITIAL_WEIGHT_KG, isArchived = true, muscleGroup = "CORE"
        ),
        ExerciseMasterEntity(
            id = "ex_heel_elevated_squat", name = "垫高脚跟深蹲",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "LEGS"
        ),
        ExerciseMasterEntity(
            id = "ex_hex_bar_deadlift_low", name = "六角杠铃硬拉（低握把）",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "LEGS"
        ),
        ExerciseMasterEntity(
            id = "ex_incline_db_press", name = "上斜哑铃卧推",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = true, muscleGroup = "CHEST"
        ),
        ExerciseMasterEntity(
            id = "ex_kneeling_shoulder_brake", name = "跪姿上肢推举制动",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = true, muscleGroup = "SHOULDERS"
        ),
        ExerciseMasterEntity(
            id = "ex_kneeling_shoulder_circle", name = "跪姿肩环绕",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
            unitSuffix = "/边", latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "SHOULDERS"
        ),
        ExerciseMasterEntity(
            id = "ex_plank_db_drag", name = "平板支撑哑铃拖拉",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
            unitSuffix = "/侧", latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "CORE"
        ),
        ExerciseMasterEntity(
            id = "ex_plate_power_clean", name = "杠铃片爆发翻举",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
            unitSuffix = "/侧", latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "FULL_BODY"
        ),
        ExerciseMasterEntity(
            id = "ex_single_arm_cable_pulldown", name = "单臂绳索高位下拉",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
            unitSuffix = "/侧", latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "BACK"
        ),
        ExerciseMasterEntity(
            id = "ex_single_arm_db_row_bench", name = "手扶凳单臂哑铃划船",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
            unitSuffix = "/侧", latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "BACK"
        ),
        ExerciseMasterEntity(
            id = "ex_single_arm_farmer_carry", name = "单手农夫行走",
            primaryMetric = MetricType.DISTANCE_M, laterality = Laterality.UNILATERAL,
            unitSuffix = "/侧", latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "FULL_BODY"
        ),
        ExerciseMasterEntity(
            id = "ex_single_arm_landmine_press", name = "单臂地雷管推举",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
            unitSuffix = "/侧", latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "SHOULDERS"
        ),
        ExerciseMasterEntity(
            id = "ex_single_leg_rdl_b_stance", name = "B站姿单腿硬拉",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.UNILATERAL,
            unitSuffix = "/侧", latestWeightKg = INITIAL_WEIGHT_KG, isArchived = true, muscleGroup = "LEGS"
        ),
        ExerciseMasterEntity(
            id = "ex_standing_bb_ohp", name = "站姿杠铃实力推",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = false, muscleGroup = "SHOULDERS"
        ),
        ExerciseMasterEntity(
            id = "ex_wide_chest_supported_row", name = "宽距胸托器械划船",
            primaryMetric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL,
            unitSuffix = null, latestWeightKg = INITIAL_WEIGHT_KG, isArchived = true, muscleGroup = "BACK"
        )
    )

    private val days = listOf(
        DaySpec(
            id = "v2_day_1",
            title = "上肢 A",
            subtitle = "肩关节热身 + 杠铃卧推超级组 + 补强三连组",
            blocks = listOf(
                BlockSpec(
                    id = "v2_day_1_block_1",
                    type = BlockType.STRAIGHT,
                    roundsMin = 2,
                    roundsMax = 2,
                    restSec = 30,
                    slots = listOf(
                        SlotSpec(
                            code = "1", exerciseId = "ex_kneeling_shoulder_circle",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 6, repsMax = 6,
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_1_block_a",
                    type = BlockType.SUPERSET,
                    roundsMin = 4,
                    roundsMax = 4,
                    restSec = 75,
                    slots = listOf(
                        SlotSpec(
                            code = "A1", exerciseId = "ex_flat_bb_bench_press",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 8, repsMax = 8,
                        ),
                        SlotSpec(
                            code = "A2", exerciseId = "ex_single_arm_db_row_bench",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 8, repsMax = 8,
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_1_block_b",
                    type = BlockType.TRISET,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 75,
                    slots = listOf(
                        SlotSpec(
                            code = "B1", exerciseId = "ex_single_arm_landmine_press",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 8, repsMax = 8,
                        ),
                        SlotSpec(
                            code = "B2", exerciseId = "ex_chin_up_isometric_hold",
                            targetWeightKg = null, durationMin = 20, durationMax = 20,
                        ),
                        SlotSpec(
                            code = "B3", exerciseId = "ex_db_lateral_raise",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 12, repsMax = 12,
                        )
                    )
                )
            )
        ),
        DaySpec(
            id = "v2_day_2",
            title = "下肢 A",
            subtitle = "高脚杯热身 + 爆发深蹲群聚 + 后链内收超级组",
            blocks = listOf(
                BlockSpec(
                    id = "v2_day_2_block_1",
                    type = BlockType.STRAIGHT,
                    roundsMin = 2,
                    roundsMax = 2,
                    restSec = 30,
                    slots = listOf(
                        SlotSpec(
                            code = "1", exerciseId = "ex_goblet_pause_squat",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 6, repsMax = 6,
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_2_block_2",
                    type = BlockType.STRAIGHT,
                    roundsMin = 2,
                    roundsMax = 2,
                    restSec = 60,
                    slots = listOf(
                        SlotSpec(
                            code = "2", exerciseId = "ex_plate_power_clean",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 3, repsMax = 3,
                            clusterPattern = "3+3", intraRestSec = 15,
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_2_block_3",
                    type = BlockType.STRAIGHT,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 120,
                    slots = listOf(
                        SlotSpec(
                            code = "3", exerciseId = "ex_heel_elevated_squat",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 4, repsMax = 4,
                            clusterPattern = "4+4", intraRestSec = 15,
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_2_block_b",
                    type = BlockType.SUPERSET,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 75,
                    slots = listOf(
                        SlotSpec(
                            code = "B1", exerciseId = "ex_db_rdl",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 8, repsMax = 8,
                        ),
                        SlotSpec(
                            code = "B2", exerciseId = "ex_copenhagen_plank",
                            targetWeightKg = null, durationMin = 25, durationMax = 25,
                        )
                    )
                )
            )
        ),
        DaySpec(
            id = "v2_day_3",
            title = "上肢 B",
            subtitle = "直臂拉举热身 + 垂直推拉 + 杠铃划船三连组",
            blocks = listOf(
                BlockSpec(
                    id = "v2_day_3_block_1",
                    type = BlockType.STRAIGHT,
                    roundsMin = 2,
                    roundsMax = 2,
                    restSec = 30,
                    slots = listOf(
                        SlotSpec(
                            code = "1", exerciseId = "ex_db_pullover",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 8, repsMax = 8,
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_3_block_a",
                    type = BlockType.SUPERSET,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 75,
                    slots = listOf(
                        SlotSpec(
                            code = "A1", exerciseId = "ex_standing_bb_ohp",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 4, repsMax = 4,
                            clusterPattern = "4+4", intraRestSec = 15,
                        ),
                        SlotSpec(
                            code = "A2", exerciseId = "ex_single_arm_cable_pulldown",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 10, repsMax = 10,
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_3_block_b",
                    type = BlockType.TRISET,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 75,
                    slots = listOf(
                        SlotSpec(
                            code = "B1", exerciseId = "ex_elevated_pushup_isometric",
                            targetWeightKg = null, durationMin = 30, durationMax = 30,
                        ),
                        SlotSpec(
                            code = "B2", exerciseId = "ex_bb_bent_over_row",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 8, repsMax = 8,
                        ),
                        SlotSpec(
                            code = "B3", exerciseId = "ex_plank_db_drag",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 8, repsMax = 8,
                        )
                    )
                )
            )
        ),
        DaySpec(
            id = "v2_day_4",
            title = "下肢 B",
            subtitle = "弓箭步热身 + 爆发硬拉群聚 + 单腿行走超级组",
            blocks = listOf(
                BlockSpec(
                    id = "v2_day_4_block_1",
                    type = BlockType.STRAIGHT,
                    roundsMin = 2,
                    roundsMax = 2,
                    restSec = 30,
                    slots = listOf(
                        SlotSpec(
                            code = "1", exerciseId = "ex_goblet_reverse_lunge",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 6, repsMax = 6,
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_4_block_2",
                    type = BlockType.STRAIGHT,
                    roundsMin = 2,
                    roundsMax = 2,
                    restSec = 60,
                    slots = listOf(
                        SlotSpec(
                            code = "2", exerciseId = "ex_db_single_arm_snatch",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 3, repsMax = 3,
                            clusterPattern = "3+3", intraRestSec = 15,
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_4_block_3",
                    type = BlockType.STRAIGHT,
                    roundsMin = 3,
                    roundsMax = 3,
                    restSec = 120,
                    slots = listOf(
                        SlotSpec(
                            code = "3", exerciseId = "ex_hex_bar_deadlift_low",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 4, repsMax = 4,
                            clusterPattern = "4+4", intraRestSec = 15,
                        )
                    )
                ),
                BlockSpec(
                    id = "v2_day_4_block_b",
                    type = BlockType.SUPERSET,
                    roundsMin = 2,
                    roundsMax = 2,
                    restSec = 75,
                    slots = listOf(
                        SlotSpec(
                            code = "B1", exerciseId = "ex_bulgarian_split_squat",
                            targetWeightKg = INITIAL_WEIGHT_KG, repsMin = 8, repsMax = 8,
                        ),
                        SlotSpec(
                            code = "B2", exerciseId = "ex_single_arm_farmer_carry",
                            targetWeightKg = INITIAL_WEIGHT_KG, distanceMeters = 30.0,
                        )
                    )
                )
            )
        )
    )

    val NEW_EXERCISE_IDS: Set<String> = setOf(
        "ex_flat_bb_bench_press",
        "ex_bb_bent_over_row",
        "ex_db_lateral_raise",
        "ex_plank_db_drag",
        "ex_goblet_pause_squat",
        "ex_db_pullover",
        "ex_goblet_reverse_lunge"
    )

    val ARCHIVED_EXERCISE_IDS: List<String> = listOf(
        "ex_incline_db_press",
        "ex_wide_chest_supported_row",
        "ex_kneeling_shoulder_brake",
        "ex_half_kneeling_hay_bale_rotation",
        "ex_single_leg_rdl_b_stance"
    )

    val LEGACY_BLOCK_IDS: List<String> = listOf(
        "v2_day_1_block_a",
        "v2_day_1_block_b",
        "v2_day_2_block_1",
        "v2_day_2_block_2",
        "v2_day_2_block_3",
        "v2_day_2_block_4",
        "v2_day_3_block_1",
        "v2_day_3_block_a",
        "v2_day_3_block_b",
        "v2_day_4_block_1",
        "v2_day_4_block_2",
        "v2_day_4_block_3",
        "v2_day_4_block_4"
    )

    val LEGACY_ONLY_BLOCK_IDS: Set<String> = setOf(
        "v2_day_2_block_4",
        "v2_day_4_block_4"
    )

    val NEW_TEMPLATE_BLOCK_IDS: Set<String> = setOf(
        "v2_day_1_block_1",
        "v2_day_2_block_b",
        "v2_day_4_block_b"
    )

    /** 内置动作部位标签（v3 迁移回填与 Seeder 共用同一份事实来源）。 */
    fun muscleGroupByExercise(): Map<String, String> =
        exerciseMasterList.associate { it.id to MuscleGroup.from(it.muscleGroup).name }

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

    fun exercises(): List<ExerciseMasterEntity> = exerciseMasterList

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

    /** 新版模板缺省负重动作应为 3 处（引体屈臂悬垂、哥本哈根侧桥、垫高俯卧撑底端等长）。 */
    const val EXPECTED_NULL_WEIGHT_SLOTS = 3
}
