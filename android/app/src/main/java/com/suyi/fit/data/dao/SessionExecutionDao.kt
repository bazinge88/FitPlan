package com.suyi.fit.data.dao

import com.suyi.fit.data.REFRESH_WEIGHT
import com.suyi.fit.data.REFRESH_EXCLUDED_WEIGHTS
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.data.entity.WorkoutSessionEntity
import com.suyi.fit.data.entity.SessionWithSets
import com.suyi.fit.domain.SessionStatus
import kotlinx.coroutines.flow.Flow

@Dao
abstract class SessionExecutionDao {

    @Query(
        """
        SELECT * FROM workout_sessions
        WHERE status IN ('ACTIVE', 'PAUSED')
        ORDER BY CASE status WHEN 'ACTIVE' THEN 0 ELSE 1 END, last_active_at DESC LIMIT 1
        """
    )
    abstract fun observeResumableSession(): Flow<WorkoutSessionEntity?>

    @Query(
        """
        SELECT * FROM workout_sessions
        WHERE status IN ('ACTIVE', 'PAUSED')
        ORDER BY CASE status WHEN 'ACTIVE' THEN 0 ELSE 1 END, last_active_at DESC LIMIT 1
        """
    )
    abstract suspend fun resumableSession(): WorkoutSessionEntity?

    @Query("SELECT * FROM workout_sessions WHERE id = :sessionId")
    abstract suspend fun session(sessionId: String): WorkoutSessionEntity?

    @Query("SELECT * FROM workout_sessions WHERE day_id_snapshot = :dayId AND status = 'PAUSED' ORDER BY last_active_at DESC LIMIT 1")
    abstract suspend fun pausedSessionForDay(dayId: String): WorkoutSessionEntity?

    @Query("SELECT * FROM workout_sessions WHERE id = :sessionId")
    abstract fun observeSession(sessionId: String): Flow<WorkoutSessionEntity?>

    @Query("SELECT * FROM logged_sets WHERE session_id = :sessionId ORDER BY completed_at ASC, round_index ASC")
    abstract fun observeSets(sessionId: String): Flow<List<LoggedSetEntity>>

    @Query("SELECT * FROM logged_sets WHERE session_id = :sessionId ORDER BY completed_at ASC")
    abstract suspend fun setsForSession(sessionId: String): List<LoggedSetEntity>

    @Transaction
    @Query("SELECT * FROM workout_sessions WHERE id = :sessionId")
    abstract suspend fun sessionWithSets(sessionId: String): SessionWithSets?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertSession(session: WorkoutSessionEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertSessionIgnore(session: WorkoutSessionEntity): Long

    @Query("SELECT COUNT(*) FROM workout_sessions WHERE id = :sessionId")
    abstract suspend fun sessionCount(sessionId: String): Int

    @Update
    abstract suspend fun updateSession(session: WorkoutSessionEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertSetIgnore(set: LoggedSetEntity): Long

    @Update
    abstract suspend fun updateSet(set: LoggedSetEntity)

    @Query("DELETE FROM logged_sets WHERE id = :setId")
    abstract suspend fun deleteSet(setId: String)

    /** 删除整次历史训练（FK ON DELETE CASCADE 自动清理关联 logged_sets）。 */
    @Query("DELETE FROM workout_sessions WHERE id = :sessionId")
    abstract suspend fun deleteSession(sessionId: String)

    @Query("UPDATE exercises_master SET latest_weight_kg = :weightKg WHERE id = :exerciseId")
    abstract suspend fun updateLatestWeight(exerciseId: String, weightKg: Double?)

    @Query(REFRESH_EXCLUDED_WEIGHTS)
    abstract suspend fun refreshExcludedWeights()

    @Query(REFRESH_WEIGHT + " WHERE id = :exerciseId")
    abstract suspend fun refreshWeight(exerciseId: String)

    @Query("SELECT * FROM logged_sets WHERE id = :id")
    abstract suspend fun loggedSet(id: String): LoggedSetEntity?

    @Transaction
    open suspend fun changeInclusion(sessionId: String, excluded: Boolean) {
        val old = session(sessionId) ?: return
        if (old.status != SessionStatus.COMPLETED && old.status != SessionStatus.ABORTED) return
        updateSession(old.copy(excludedFromStats = excluded))
        refreshSessionWeights(sessionId)
    }

    private suspend fun refreshSessionWeights(sessionId: String) {
        setsForSession(sessionId).filter { !it.isWarmup && it.actualWeightKg != null }
            .map { it.exerciseId }.distinct().forEach { refreshWeight(it) }
    }

    @Transaction
    open suspend fun saveCursor(cursor: WorkoutSessionEntity) {
        updateSession(cursor)
        if (cursor.excludedFromStats) refreshSessionWeights(cursor.id)
    }

    @Transaction
    open suspend fun editHistorySet(set: LoggedSetEntity) {
        updateSet(set)
        refreshWeight(set.exerciseId)
    }

    @Transaction
    open suspend fun deleteHistorySet(setId: String) {
        val old = loggedSet(setId) ?: return
        deleteSet(setId)
        if (!old.isWarmup) refreshWeight(old.exerciseId)
    }

    @Transaction
    open suspend fun deleteHistorySession(sessionId: String) {
        val exercises = setsForSession(sessionId).filterNot { it.isWarmup }.map { it.exerciseId }.distinct()
        deleteSession(sessionId)
        exercises.forEach { refreshWeight(it) }
    }

    @Query("SELECT COUNT(*) FROM logged_sets WHERE session_id = :sessionId")
    abstract suspend fun setCount(sessionId: String): Int

    @Query("SELECT COUNT(*) FROM logged_sets WHERE session_id = :sessionId AND block_id_snapshot = :blockId")
    abstract suspend fun setCountForBlock(sessionId: String, blockId: String): Int

    @Query("SELECT * FROM workout_sessions ORDER BY started_at ASC")
    abstract suspend fun allSessions(): List<WorkoutSessionEntity>

    @Query("SELECT * FROM logged_sets ORDER BY completed_at ASC")
    abstract suspend fun allSets(): List<LoggedSetEntity>

    @Query("SELECT COUNT(*) FROM logged_sets")
    abstract suspend fun totalSetCount(): Int

    @Query(
        """
        UPDATE workout_sessions SET
            status = :status,
            last_active_at = :lastActiveAt,
            active_block_id = :activeBlockId,
            active_round_index = :roundIndex,
            active_slot_index = :slotIndex,
            cluster_stage = :clusterStage,
            cluster_splits_json = :clusterSplitsJson,
            rest_kind = :restKind,
            rest_duration_sec = :restDurationSec,
            rest_target_elapsed_ms = :restTargetElapsedMs,
            rest_wall_deadline_ms = :restWallDeadlineMs
        WHERE id = :sessionId
        """
    )
    abstract suspend fun updateCursor(
        sessionId: String,
        status: SessionStatus,
        lastActiveAt: Long,
        activeBlockId: String?,
        roundIndex: Int,
        slotIndex: Int,
        clusterStage: Int,
        clusterSplitsJson: String?,
        restKind: String?,
        restDurationSec: Int?,
        restTargetElapsedMs: Long?,
        restWallDeadlineMs: Long?
    )

    @Query("UPDATE workout_sessions SET status = :status, finished_at = :finishedAt, last_active_at = :finishedAt WHERE id = :sessionId")
    abstract suspend fun closeSession(sessionId: String, status: SessionStatus, finishedAt: Long)

    /**
     * 原子落盘：写组明细 + 回写缺省负重 + 推进状态机游标，三者在同一事务内提交。
     * 任何一步失败都整体回滚，杜绝"组数写了但游标没动"的半截状态。
     */
    @Transaction
    open suspend fun logSetAtomically(
        set: LoggedSetEntity,
        weightToRemember: Double?,
        cursorSession: WorkoutSessionEntity
    ): Boolean {
        val inserted = insertSetIgnore(set)
        if (inserted == -1L) return false
        if (weightToRemember != null) {
            updateLatestWeight(set.exerciseId, weightToRemember)
        }
        updateSession(cursorSession)
        return true
    }

    /**
     * 单步原子撤销：删掉刚写入的组 + 按需恢复动作主档上次负重 + 回滚会话游标，三者同事务提交。
     */
    @Transaction
    open suspend fun undoSetAtomically(
        setId: String,
        exerciseId: String,
        restoreWeight: Boolean,
        previousWeightKg: Double?,
        cursorSession: WorkoutSessionEntity
    ) {
        deleteSet(setId)
        if (restoreWeight) {
            updateLatestWeight(exerciseId, previousWeightKg)
        }
        updateSession(cursorSession)
    }
}
