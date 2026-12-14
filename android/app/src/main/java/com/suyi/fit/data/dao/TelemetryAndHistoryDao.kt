package com.suyi.fit.data.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Update
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.domain.CalendarDay
import com.suyi.fit.domain.ExerciseLibraryRow
import com.suyi.fit.domain.ExercisePrSummary
import com.suyi.fit.domain.ExerciseTelemetryPoint
import com.suyi.fit.domain.SessionTimelineRow
import kotlinx.coroutines.flow.Flow

@Dao
interface TelemetryAndHistoryDao {

    /**
     * 单动作曲线：一条 SQL 聚合出所有点列。
     * 走 (exercise_id, is_warmup, completed_at) 覆盖索引；
     * 单侧动作容量 ×2.0 校准为双侧真实容量。
     */
    @Query(
        """
        SELECT
            date(l.completed_at / 1000, 'unixepoch', 'localtime') AS sessionDate,
            MAX(l.actual_weight_kg) AS topWeightKg,
            MAX(CASE WHEN l.actual_reps > 0 AND l.actual_weight_kg > 0
                THEN l.actual_weight_kg * (1.0 + l.actual_reps / 30.0) END) AS estimated1RmKg,
            COALESCE(SUM(COALESCE(l.actual_weight_kg, 0) * COALESCE(l.actual_reps, 0) *
                CASE WHEN l.laterality_snapshot = 'UNILATERAL' THEN 2.0 ELSE 1.0 END), 0) AS sessionVolumeKg,
            MAX(l.actual_duration_sec) AS maxDurationSec,
            MAX(l.actual_distance_meters) AS maxDistanceMeters,
            (SELECT group_concat(brief, ' / ') FROM (
                SELECT CASE
                    WHEN l2.primary_metric_snapshot = 'WEIGHT_REPS'
                        THEN printf('%gkg×%s', COALESCE(l2.actual_weight_kg, 0),
                            COALESCE(l2.cluster_splits_done, CAST(l2.actual_reps AS TEXT)))
                    WHEN l2.primary_metric_snapshot = 'ISOMETRIC_SEC'
                        THEN printf('%ds', COALESCE(l2.actual_duration_sec, 0))
                    ELSE printf('%gm', COALESCE(l2.actual_distance_meters, 0))
                END AS brief
                FROM logged_sets l2
                WHERE l2.exercise_id = l.exercise_id
                  AND l2.is_warmup = 0
                  AND date(l2.completed_at / 1000, 'unixepoch', 'localtime')
                      = date(l.completed_at / 1000, 'unixepoch', 'localtime')
                ORDER BY l2.completed_at ASC
            )) AS setsBrief
        FROM logged_sets l
        WHERE l.exercise_id = :exerciseId
          AND l.is_warmup = 0
          AND l.completed_at >= :fromMillis
        GROUP BY date(l.completed_at / 1000, 'unixepoch', 'localtime')
        ORDER BY sessionDate ASC
        """
    )
    suspend fun telemetry(exerciseId: String, fromMillis: Long): List<ExerciseTelemetryPoint>

    /** 历史 PR 极值，供曲线 PR 基准线与徽章使用。 */
    @Query(
        """
        SELECT
            MAX(actual_weight_kg) AS maxWeightKg,
            MAX(CASE WHEN actual_reps > 0 AND actual_weight_kg > 0
                THEN actual_weight_kg * (1.0 + actual_reps / 30.0) END) AS bestE1RmKg,
            MAX(actual_duration_sec) AS maxDurationSec,
            MAX(actual_distance_meters) AS maxDistanceMeters,
            COUNT(*) AS totalSets,
            MIN(completed_at) AS firstAt,
            MAX(completed_at) AS lastAt
        FROM logged_sets
        WHERE exercise_id = :exerciseId AND is_warmup = 0
        """
    )
    suspend fun prSummary(exerciseId: String): ExercisePrSummary

    /** 排除指定会话后的历史 PR，用于完赛战报准确判定"本次新 PR"。 */
    @Query(
        """
        SELECT
            MAX(actual_weight_kg) AS maxWeightKg,
            MAX(CASE WHEN actual_reps > 0 AND actual_weight_kg > 0
                THEN actual_weight_kg * (1.0 + actual_reps / 30.0) END) AS bestE1RmKg,
            MAX(actual_duration_sec) AS maxDurationSec,
            MAX(actual_distance_meters) AS maxDistanceMeters,
            COUNT(*) AS totalSets,
            MIN(completed_at) AS firstAt,
            MAX(completed_at) AS lastAt
        FROM logged_sets
        WHERE exercise_id = :exerciseId AND is_warmup = 0 AND session_id != :excludeSessionId
        """
    )
    suspend fun prSummaryExcludingSession(exerciseId: String, excludeSessionId: String): ExercisePrSummary

    /** In-situ Peek：该动作最近一次训练的全部组次。 */
    @Query(
        """
        SELECT * FROM logged_sets
        WHERE exercise_id = :exerciseId AND is_warmup = 0
          AND session_id = (
              SELECT session_id FROM logged_sets
              WHERE exercise_id = :exerciseId AND is_warmup = 0
              ORDER BY completed_at DESC LIMIT 1
          )
        ORDER BY completed_at ASC
        """
    )
    suspend fun lastSessionSets(exerciseId: String): List<LoggedSetEntity>

    /** 最近若干条该动作正式工作组（时间倒序），走覆盖索引供智能负重推荐分析。 */
    @Query(
        """
        SELECT * FROM logged_sets
        WHERE exercise_id = :exerciseId AND is_warmup = 0
        ORDER BY completed_at DESC
        LIMIT :limit
        """
    )
    suspend fun recentWorkingSets(exerciseId: String, limit: Int = 40): List<LoggedSetEntity>

    /** 月历打卡点阵：按本地日聚合有有效打卡的日期（热身组不计入工作容量）。 */
    @Query(
        """
        SELECT
            date(s.started_at / 1000, 'unixepoch', 'localtime') AS day,
            COUNT(DISTINCT s.id) AS sessionCount,
            SUM(CASE WHEN l.is_warmup = 0 THEN 1 ELSE 0 END) AS setCount,
            COALESCE(SUM(CASE WHEN l.is_warmup = 0 THEN
                COALESCE(l.actual_weight_kg, 0) * COALESCE(l.actual_reps, 0) *
                CASE WHEN l.laterality_snapshot = 'UNILATERAL' THEN 2.0 ELSE 1.0 END
            ELSE 0 END), 0) AS volumeKg
        FROM workout_sessions s
        JOIN logged_sets l ON l.session_id = s.id
        WHERE s.started_at BETWEEN :fromMillis AND :toMillis
        GROUP BY day
        ORDER BY day ASC
        """
    )
    suspend fun calendarDays(fromMillis: Long, toMillis: Long): List<CalendarDay>

    @Query(
        """
        SELECT
            date(s.started_at / 1000, 'unixepoch', 'localtime') AS day,
            COUNT(DISTINCT s.id) AS sessionCount,
            SUM(CASE WHEN l.is_warmup = 0 THEN 1 ELSE 0 END) AS setCount,
            COALESCE(SUM(CASE WHEN l.is_warmup = 0 THEN
                COALESCE(l.actual_weight_kg, 0) * COALESCE(l.actual_reps, 0) *
                CASE WHEN l.laterality_snapshot = 'UNILATERAL' THEN 2.0 ELSE 1.0 END
            ELSE 0 END), 0) AS volumeKg
        FROM workout_sessions s
        JOIN logged_sets l ON l.session_id = s.id
        WHERE s.started_at BETWEEN :fromMillis AND :toMillis
        GROUP BY day
        ORDER BY day ASC
        """
    )
    fun observeCalendarDays(fromMillis: Long, toMillis: Long): Flow<List<CalendarDay>>

    /** 倒序时间轴：过滤 0 组空会话，热身组不计入工作容量。 */
    @Query(
        """
        SELECT
            s.id AS id,
            s.day_title_snapshot AS dayTitle,
            s.started_at AS startedAt,
            s.finished_at AS finishedAt,
            SUM(CASE WHEN l.is_warmup = 0 THEN 1 ELSE 0 END) AS setCount,
            COALESCE(SUM(CASE WHEN l.is_warmup = 0 THEN
                COALESCE(l.actual_weight_kg, 0) * COALESCE(l.actual_reps, 0) *
                CASE WHEN l.laterality_snapshot = 'UNILATERAL' THEN 2.0 ELSE 1.0 END
            ELSE 0 END), 0) AS volumeKg
        FROM workout_sessions s
        JOIN logged_sets l ON l.session_id = s.id
        WHERE s.status IN ('COMPLETED', 'ABORTED')
        GROUP BY s.id
        HAVING COUNT(l.id) > 0
        ORDER BY s.started_at DESC
        LIMIT :limit
        """
    )
    suspend fun timeline(limit: Int): List<SessionTimelineRow>

    @Query(
        """
        SELECT
            s.id AS id,
            s.day_title_snapshot AS dayTitle,
            s.started_at AS startedAt,
            s.finished_at AS finishedAt,
            SUM(CASE WHEN l.is_warmup = 0 THEN 1 ELSE 0 END) AS setCount,
            COALESCE(SUM(CASE WHEN l.is_warmup = 0 THEN
                COALESCE(l.actual_weight_kg, 0) * COALESCE(l.actual_reps, 0) *
                CASE WHEN l.laterality_snapshot = 'UNILATERAL' THEN 2.0 ELSE 1.0 END
            ELSE 0 END), 0) AS volumeKg
        FROM workout_sessions s
        JOIN logged_sets l ON l.session_id = s.id
        WHERE s.status IN ('COMPLETED', 'ABORTED')
        GROUP BY s.id
        HAVING COUNT(l.id) > 0
        ORDER BY s.started_at DESC
        LIMIT :limit
        """
    )
    fun observeTimeline(limit: Int): Flow<List<SessionTimelineRow>>

    @Query("SELECT * FROM logged_sets WHERE session_id = :sessionId ORDER BY completed_at ASC, round_index ASC")
    suspend fun setsForSession(sessionId: String): List<LoggedSetEntity>

    @Query("SELECT * FROM logged_sets WHERE session_id = :sessionId ORDER BY completed_at ASC, round_index ASC")
    fun observeSetsForSession(sessionId: String): Flow<List<LoggedSetEntity>>

    /** 动作库 / PR 看板：所有活跃或有历史记录的动作及其全量 PR 极值。 */
    @Query(
        """
        SELECT
            e.id AS exerciseId,
            e.name AS name,
            e.primary_metric AS metric,
            e.laterality AS laterality,
            COUNT(l.id) AS totalWorkingSets,
            MAX(l.actual_weight_kg) AS maxWeightKg,
            MAX(CASE WHEN l.actual_reps > 0 AND l.actual_weight_kg > 0
                THEN l.actual_weight_kg * (1.0 + l.actual_reps / 30.0) END) AS bestE1RmKg,
            MAX(l.actual_duration_sec) AS maxDurationSec,
            MAX(l.actual_distance_meters) AS maxDistanceMeters,
            MAX(l.completed_at) AS lastTrainedAt
        FROM exercises_master e
        LEFT JOIN logged_sets l ON l.exercise_id = e.id AND l.is_warmup = 0
        WHERE e.is_archived = 0 OR l.id IS NOT NULL
        GROUP BY e.id
        ORDER BY CASE WHEN MAX(l.completed_at) IS NULL THEN 1 ELSE 0 END, MAX(l.completed_at) DESC, e.name ASC
        """
    )
    fun observeExerciseLibrary(): Flow<List<ExerciseLibraryRow>>

    @Update
    suspend fun updateSet(set: LoggedSetEntity)
}
