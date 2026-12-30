package com.suyi.fit.data.dao

import com.suyi.fit.data.WORKING_SETS
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.suyi.fit.data.entity.SetVideoReportEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface VideoReportDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(report: SetVideoReportEntity)

    @Update
    suspend fun update(report: SetVideoReportEntity)

    @Query("SELECT * FROM set_video_reports WHERE id = :id")
    suspend fun byId(id: String): SetVideoReportEntity?

    @Query("SELECT * FROM set_video_reports ORDER BY created_at DESC LIMIT :limit")
    fun observeAll(limit: Int = 100): Flow<List<SetVideoReportEntity>>

    @Query("SELECT * FROM set_video_reports WHERE exercise_id = :exerciseId ORDER BY created_at DESC")
    fun observeForExercise(exerciseId: String): Flow<List<SetVideoReportEntity>>

    @Query("SELECT * FROM set_video_reports WHERE exercise_id = :exerciseId ORDER BY created_at DESC LIMIT :limit")
    suspend fun recentForExercise(exerciseId: String, limit: Int = 10): List<SetVideoReportEntity>

    @Query("SELECT * FROM set_video_reports WHERE created_at >= :fromMillis ORDER BY created_at DESC LIMIT :limit")
    suspend fun recentAll(fromMillis: Long, limit: Int = 12): List<SetVideoReportEntity>

    @Query("""
        SELECT r.* FROM set_video_reports r
        WHERE r.created_at BETWEEN :fromMillis AND :toMillis
          AND r.exercise_id != 'free_vision'
          AND (r.session_id IS NULL OR EXISTS (
              SELECT 1 FROM $WORKING_SETS l WHERE l.session_id = r.session_id AND l.exercise_id = r.exercise_id
          ))
          AND (r.logged_set_id IS NULL OR r.logged_set_id IN (SELECT id FROM $WORKING_SETS))
        ORDER BY r.created_at DESC LIMIT 8
    """)
    suspend fun recentForCoach(fromMillis: Long, toMillis: Long): List<SetVideoReportEntity>

    @Query("SELECT COUNT(*) FROM set_video_reports WHERE local_video_uri = :uri AND id != :exceptId")
    suspend fun otherReferences(uri: String, exceptId: String): Int

    @Query("DELETE FROM set_video_reports WHERE id = :id")
    suspend fun delete(id: String)
}
