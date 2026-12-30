package com.suyi.fit.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import com.suyi.fit.data.entity.BlockExerciseEntity
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.data.entity.WorkoutBlockEntity
import com.suyi.fit.data.entity.WorkoutDayEntity
import com.suyi.fit.data.entity.BlockWithSlots
import com.suyi.fit.data.entity.DayWithBlocks
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkoutPlanDao {

    @Transaction
    @Query("SELECT * FROM workout_days WHERE is_archived = 0 ORDER BY sort_order ASC")
    fun observeDays(): Flow<List<DayWithBlocks>>

    @Transaction
    @Query("SELECT * FROM workout_days WHERE id = :dayId")
    suspend fun dayWithBlocks(dayId: String): DayWithBlocks?

    @Transaction
    @Query("SELECT * FROM workout_days WHERE is_archived = 0 ORDER BY sort_order ASC")
    suspend fun allDays(): List<DayWithBlocks>

    @Query("SELECT * FROM workout_days ORDER BY sort_order ASC")
    suspend fun allDaysIncludingArchived(): List<WorkoutDayEntity>

    @Transaction
    @Query("SELECT * FROM workout_blocks WHERE day_id = :dayId ORDER BY sort_order ASC")
    suspend fun blocksForDay(dayId: String): List<BlockWithSlots>

    @Query("SELECT s.* FROM block_exercises s INNER JOIN workout_blocks b ON b.id = s.block_id WHERE b.day_id = :dayId ORDER BY b.sort_order ASC, s.sort_order ASC")
    suspend fun slotsForDay(dayId: String): List<BlockExerciseEntity>

    @Query("SELECT * FROM block_exercises ORDER BY block_id ASC, sort_order ASC")
    fun observeSlots(): Flow<List<BlockExerciseEntity>>

    @Query("SELECT * FROM block_exercises WHERE block_id = :blockId ORDER BY sort_order ASC")
    suspend fun slotsForBlock(blockId: String): List<BlockExerciseEntity>

    @Query("SELECT * FROM block_exercises WHERE id = :slotId")
    suspend fun slot(slotId: String): BlockExerciseEntity?

    @Query("SELECT * FROM workout_blocks WHERE id = :blockId")
    suspend fun block(blockId: String): WorkoutBlockEntity?

    @Query("SELECT * FROM workout_blocks ORDER BY day_id ASC, sort_order ASC")
    fun observeBlocks(): Flow<List<WorkoutBlockEntity>>

    @Query("SELECT * FROM exercises_master WHERE is_archived = 0 ORDER BY name ASC")
    fun observeExercises(): Flow<List<ExerciseMasterEntity>>

    @Query("SELECT * FROM exercises_master WHERE id = :exerciseId")
    suspend fun exercise(exerciseId: String): ExerciseMasterEntity?

    @Query("""
        SELECT DISTINCT e.* FROM exercises_master e
        JOIN block_exercises s ON s.exercise_id = e.id
        JOIN workout_blocks b ON b.id = s.block_id
        WHERE b.day_id = :dayId
    """)
    suspend fun exercisesForDay(dayId: String): List<ExerciseMasterEntity>

    @Query("SELECT COUNT(*) FROM workout_days")
    suspend fun dayCount(): Int

    @Query("SELECT * FROM workout_blocks ORDER BY day_id ASC, sort_order ASC")
    suspend fun allBlocks(): List<WorkoutBlockEntity>

    @Query("SELECT * FROM block_exercises ORDER BY block_id ASC, sort_order ASC")
    suspend fun allSlots(): List<BlockExerciseEntity>

    @Query("SELECT * FROM exercises_master ORDER BY id ASC")
    suspend fun allExercises(): List<ExerciseMasterEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDay(day: WorkoutDayEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertBlocks(blocks: List<WorkoutBlockEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertExercises(exercises: List<ExerciseMasterEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSlots(slots: List<BlockExerciseEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertExercise(exercise: ExerciseMasterEntity): Long

    /** 使用 @Upsert（ON CONFLICT DO UPDATE）而非 REPLACE，避免触发父表外键 ON DELETE CASCADE。 */
    @Upsert
    suspend fun upsertDay(day: WorkoutDayEntity)

    @Upsert
    suspend fun upsertBlock(block: WorkoutBlockEntity)

    @Upsert
    suspend fun upsertExercise(exercise: ExerciseMasterEntity)

    @Upsert
    suspend fun upsertSlot(slot: BlockExerciseEntity)

    @Update
    suspend fun updateDay(day: WorkoutDayEntity)

    @Update
    suspend fun updateBlock(block: WorkoutBlockEntity)

    @Update
    suspend fun updateSlot(slot: BlockExerciseEntity)

    @Update
    suspend fun updateExercise(exercise: ExerciseMasterEntity)

    @Query("UPDATE block_exercises SET target_weight_kg = :weightKg WHERE id = :slotId")
    suspend fun updateSlotWeight(slotId: String, weightKg: Double?)

    @Query("UPDATE workout_blocks SET target_rounds_min = :min, target_rounds_max = MAX(:min, :max) WHERE id = :blockId")
    suspend fun updateBlockRounds(blockId: String, min: Int, max: Int)

    @Query("UPDATE exercises_master SET latest_weight_kg = :weightKg WHERE id = :exerciseId")
    suspend fun updateLatestWeight(exerciseId: String, weightKg: Double?)

    @Query("UPDATE workout_days SET is_archived = 1 WHERE id = :dayId")
    suspend fun archiveDay(dayId: String)

    @Query("UPDATE workout_days SET title = :title, subtitle = :subtitle WHERE id = :dayId")
    suspend fun updateDayMeta(dayId: String, title: String, subtitle: String)

    @Query("UPDATE workout_days SET sort_order = :sortOrder WHERE id = :dayId")
    suspend fun updateDaySortOrder(dayId: String, sortOrder: Int)

    @Query("UPDATE workout_blocks SET sort_order = :sortOrder WHERE id = :blockId")
    suspend fun updateBlockSortOrder(blockId: String, sortOrder: Int)

    @Query("UPDATE exercises_master SET is_archived = 1 WHERE id IN (:ids)")
    suspend fun archiveExercises(ids: List<String>)

    @Query("DELETE FROM workout_blocks WHERE id IN (:ids)")
    suspend fun deleteBlocks(ids: List<String>)

    @Query("DELETE FROM workout_blocks WHERE id = :blockId")
    suspend fun deleteBlock(blockId: String)

    @Query("DELETE FROM block_exercises WHERE id = :slotId")
    suspend fun deleteSlot(slotId: String)

    @Query("DELETE FROM workout_days WHERE id = :dayId")
    suspend fun deleteDay(dayId: String)
}
