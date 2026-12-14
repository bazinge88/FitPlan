package com.suyi.fit.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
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
 * v2 数据库：全新 version = 1 起点（v1 的 IndexedDB 数据经 JSON 导入，
 * 而非 SQL 迁移）。exportSchema = true，为未来 1→2 演进留下可审计的 schema 快照。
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
    version = 1,
    exportSchema = true
)
@TypeConverters(FitLogConverters::class)
abstract class FitDatabase : RoomDatabase() {
    abstract fun workoutPlanDao(): WorkoutPlanDao
    abstract fun sessionExecutionDao(): SessionExecutionDao
    abstract fun telemetryAndHistoryDao(): TelemetryAndHistoryDao

    companion object {
        const val NAME = "fit.db"

        fun build(context: Context): FitDatabase =
            Room.databaseBuilder(context.applicationContext, FitDatabase::class.java, NAME)
                .build()
    }
}
