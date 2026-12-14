package com.suyi.fit.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.suyi.fit.data.dao.SessionExecutionDao
import com.suyi.fit.data.dao.TelemetryAndHistoryDao
import com.suyi.fit.data.dao.WorkoutPlanDao
import com.suyi.fit.data.entity.BlockExerciseEntity
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.data.entity.WorkoutBlockEntity
import com.suyi.fit.data.entity.WorkoutDayEntity
import com.suyi.fit.data.entity.WorkoutSessionEntity
import com.suyi.fit.domain.FitLogConverters

/**
 * v2 数据库：exportSchema = true，显式维护所有 Migration。
 * - v1 -> v2：workout_sessions 新增 pending_optional_round 与 completed_block_ids，
 *   修复非线性跳块与弹性加轮在进程被杀后的断点恢复。
 *
 * 严禁 fallbackToDestructiveMigration：任何版本不匹配都必须显式失败。
 */
@Database(
    entities = [
        WorkoutDayEntity::class,
        WorkoutBlockEntity::class,
        ExerciseMasterEntity::class,
        BlockExerciseEntity::class,
        WorkoutSessionEntity::class,
        LoggedSetEntity::class
    ],
    version = 2,
    exportSchema = true
)
@TypeConverters(FitLogConverters::class)
abstract class FitDatabase : RoomDatabase() {
    abstract fun workoutPlanDao(): WorkoutPlanDao
    abstract fun sessionExecutionDao(): SessionExecutionDao
    abstract fun telemetryAndHistoryDao(): TelemetryAndHistoryDao

    companion object {
        const val NAME = "fit.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE workout_sessions ADD COLUMN pending_optional_round INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE workout_sessions ADD COLUMN completed_block_ids TEXT"
                )
            }
        }

        fun build(context: Context): FitDatabase =
            Room.databaseBuilder(context.applicationContext, FitDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
