package com.suyi.fit.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.suyi.fit.data.entity.AiPlanRevisionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AiRevisionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(revision: AiPlanRevisionEntity)

    @Query("SELECT * FROM ai_plan_revisions WHERE reverted = 0 ORDER BY created_at DESC LIMIT 1")
    fun observeLatestActive(): Flow<AiPlanRevisionEntity?>

    @Query("SELECT * FROM ai_plan_revisions WHERE reverted = 0 ORDER BY created_at DESC LIMIT 1")
    suspend fun latestActive(): AiPlanRevisionEntity?

    @Query("UPDATE ai_plan_revisions SET reverted = 1 WHERE id = :id")
    suspend fun markReverted(id: String)
}
