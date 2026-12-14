package com.suyi.fit.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.RestKind
import com.suyi.fit.domain.SessionStatus

// ---------------------------------------------------------------------------
// A. 多态模板层：可随时编辑/重排，与历史快照无任何外键耦合
// ---------------------------------------------------------------------------

@Entity(tableName = "workout_days")
data class WorkoutDayEntity(
    @PrimaryKey val id: String,
    val title: String,
    val subtitle: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "is_archived") val isArchived: Boolean = false
)

@Entity(
    tableName = "workout_blocks",
    foreignKeys = [
        ForeignKey(
            entity = WorkoutDayEntity::class,
            parentColumns = ["id"],
            childColumns = ["day_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("day_id")]
)
data class WorkoutBlockEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "day_id") val dayId: String,
    @ColumnInfo(name = "block_type") val blockType: BlockType,
    @ColumnInfo(name = "target_rounds_min") val targetRoundsMin: Int,
    @ColumnInfo(name = "target_rounds_max") val targetRoundsMax: Int,
    @ColumnInfo(name = "rest_after_round_sec") val restAfterRoundSec: Int,
    @ColumnInfo(name = "sort_order") val sortOrder: Int
)

@Entity(tableName = "exercises_master")
data class ExerciseMasterEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "primary_metric") val primaryMetric: MetricType,
    val laterality: Laterality,
    @ColumnInfo(name = "unit_suffix") val unitSuffix: String? = null,
    /** 渐进式缺省负重：null 表示"待填"，首次打卡时在同一事务内回写。 */
    @ColumnInfo(name = "latest_weight_kg") val latestWeightKg: Double? = null,
    @ColumnInfo(name = "is_archived") val isArchived: Boolean = false
)

@Entity(
    tableName = "block_exercises",
    foreignKeys = [
        ForeignKey(
            entity = WorkoutBlockEntity::class,
            parentColumns = ["id"],
            childColumns = ["block_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ExerciseMasterEntity::class,
            parentColumns = ["id"],
            childColumns = ["exercise_id"],
            onDelete = ForeignKey.NO_ACTION
        )
    ],
    indices = [Index("block_id"), Index("exercise_id")]
)
data class BlockExerciseEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "block_id") val blockId: String,
    @ColumnInfo(name = "exercise_id") val exerciseId: String,
    val code: String,
    @ColumnInfo(name = "target_weight_kg") val targetWeightKg: Double? = null,
    @ColumnInfo(name = "target_reps_min") val targetRepsMin: Int? = null,
    @ColumnInfo(name = "target_reps_max") val targetRepsMax: Int? = null,
    /** 群聚形态，如 "3+3" / "4+4" / "5+5"。 */
    @ColumnInfo(name = "cluster_pattern") val clusterPattern: String? = null,
    @ColumnInfo(name = "intra_set_rest_sec") val intraSetRestSec: Int? = null,
    @ColumnInfo(name = "target_duration_sec_min") val targetDurationSecMin: Int? = null,
    @ColumnInfo(name = "target_duration_sec_max") val targetDurationSecMax: Int? = null,
    @ColumnInfo(name = "target_distance_meters") val targetDistanceMeters: Double? = null,
    @ColumnInfo(name = "cue_text") val cueText: String? = null,
    @ColumnInfo(name = "final_set_cue_text") val finalSetCueText: String? = null,
    @ColumnInfo(name = "sort_order") val sortOrder: Int
)

// ---------------------------------------------------------------------------
// B. 不可变历史快照层：只保留 session 级联，不指向模板层
// ---------------------------------------------------------------------------

@Entity(
    tableName = "workout_sessions",
    indices = [
        Index("status", "last_active_at"),
        Index("started_at")
    ]
)
data class WorkoutSessionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "day_id_snapshot") val dayIdSnapshot: String,
    @ColumnInfo(name = "day_title_snapshot") val dayTitleSnapshot: String,
    val status: SessionStatus,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "last_active_at") val lastActiveAt: Long,
    @ColumnInfo(name = "finished_at") val finishedAt: Long? = null,
    @ColumnInfo(name = "active_block_id") val activeBlockId: String? = null,
    @ColumnInfo(name = "active_round_index") val activeRoundIndex: Int = 0,
    @ColumnInfo(name = "active_slot_index") val activeSlotIndex: Int = 0,
    @ColumnInfo(name = "cluster_stage") val clusterStage: Int = 0,
    @ColumnInfo(name = "cluster_splits_json") val clusterSplitsJson: String? = null,
    @ColumnInfo(name = "rest_kind") val restKind: RestKind? = null,
    @ColumnInfo(name = "rest_duration_sec") val restDurationSec: Int? = null,
    /** 单调时钟目标：SystemClock.elapsedRealtime() 基准，息屏/后台不漂移。 */
    @ColumnInfo(name = "rest_target_elapsed_ms") val restTargetElapsedMs: Long? = null,
    /** 墙钟兜底：进程被杀且设备重启后 elapsedRealtime 归零时使用。 */
    @ColumnInfo(name = "rest_wall_deadline_ms") val restWallDeadlineMs: Long? = null,
    /** v2 新增：是否处于弹性加轮待确认态，进程被杀恢复不丢失。 */
    @ColumnInfo(name = "pending_optional_round", defaultValue = "0") val pendingOptionalRound: Boolean = false,
    /** v2 新增：已完成块 ID 列表（逗号分隔），支撑非线性跳块后的准确冷启动恢复。 */
    @ColumnInfo(name = "completed_block_ids") val completedBlockIds: String? = null
)

@Entity(
    tableName = "logged_sets",
    foreignKeys = [
        ForeignKey(
            entity = WorkoutSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("exercise_id", "is_warmup", "completed_at"),
        Index("session_id", "completed_at"),
        Index("completed_at")
    ]
)
data class LoggedSetEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "exercise_id") val exerciseId: String,
    @ColumnInfo(name = "exercise_name_snapshot") val exerciseNameSnapshot: String,
    @ColumnInfo(name = "block_id_snapshot") val blockIdSnapshot: String,
    @ColumnInfo(name = "block_label_snapshot") val blockLabelSnapshot: String,
    @ColumnInfo(name = "block_type_snapshot") val blockTypeSnapshot: BlockType,
    @ColumnInfo(name = "primary_metric_snapshot") val primaryMetricSnapshot: MetricType,
    @ColumnInfo(name = "laterality_snapshot") val lateralitySnapshot: Laterality,
    @ColumnInfo(name = "round_index") val roundIndex: Int,
    @ColumnInfo(name = "is_cluster_set") val isClusterSet: Boolean,
    @ColumnInfo(name = "cluster_splits_done") val clusterSplitsDone: String? = null,
    @ColumnInfo(name = "actual_weight_kg") val actualWeightKg: Double? = null,
    @ColumnInfo(name = "actual_reps") val actualReps: Int? = null,
    @ColumnInfo(name = "actual_duration_sec") val actualDurationSec: Int? = null,
    @ColumnInfo(name = "actual_distance_meters") val actualDistanceMeters: Double? = null,
    @ColumnInfo(name = "is_warmup") val isWarmup: Boolean = false,
    @ColumnInfo(name = "completed_at") val completedAt: Long
)
