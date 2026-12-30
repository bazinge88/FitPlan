package com.suyi.fit.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.suyi.fit.data.dao.AiRevisionDao
import com.suyi.fit.data.dao.SessionExecutionDao
import com.suyi.fit.data.dao.TelemetryAndHistoryDao
import com.suyi.fit.data.dao.VideoReportDao
import com.suyi.fit.data.dao.WorkoutPlanDao
import com.suyi.fit.data.entity.AiPlanRevisionEntity
import com.suyi.fit.data.entity.BlockExerciseEntity
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.data.entity.SetVideoReportEntity
import com.suyi.fit.data.entity.WorkoutBlockEntity
import com.suyi.fit.data.entity.WorkoutDayEntity
import com.suyi.fit.data.entity.WorkoutSessionEntity
import com.suyi.fit.data.seed.SeedPlan
import com.suyi.fit.domain.FitLogConverters

/**
 * v3 数据库：exportSchema = true，显式维护所有 Migration。
 * - v1 -> v2：workout_sessions 新增 pending_optional_round 与 completed_block_ids，
 *   修复非线性跳块与弹性加轮在进程被杀后的断点恢复。
 * - v2 -> v3：logged_sets 新增 rpe（可选用力程度），exercises_master 新增 muscle_group
 *   （训练部位标签，迁移时回填内置动作，未知动作落 OTHER）。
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
        LoggedSetEntity::class,
        AiPlanRevisionEntity::class,
        SetVideoReportEntity::class
    ],
    version = 7,
    exportSchema = true
)
@TypeConverters(FitLogConverters::class)
abstract class FitDatabase : RoomDatabase() {
    abstract fun workoutPlanDao(): WorkoutPlanDao
    abstract fun sessionExecutionDao(): SessionExecutionDao
    abstract fun telemetryAndHistoryDao(): TelemetryAndHistoryDao
    abstract fun aiRevisionDao(): AiRevisionDao
    abstract fun videoReportDao(): VideoReportDao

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

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE logged_sets ADD COLUMN rpe INTEGER")
                db.execSQL(
                    "ALTER TABLE exercises_master ADD COLUMN muscle_group TEXT NOT NULL DEFAULT 'OTHER'"
                )
                for ((exerciseId, group) in SeedPlan.muscleGroupByExercise()) {
                    db.execSQL(
                        "UPDATE exercises_master SET muscle_group = ? WHERE id = ?",
                        arrayOf(group, exerciseId)
                    )
                }
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE workout_sessions ADD COLUMN execution_state_json TEXT")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ai_plan_revisions` (
                        `id` TEXT NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        `prompt_summary` TEXT NOT NULL,
                        `ai_explanation` TEXT NOT NULL,
                        `diff_summary` TEXT NOT NULL,
                        `template_snapshot_json` TEXT NOT NULL,
                        `reverted` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_ai_plan_revisions_created_at` ON `ai_plan_revisions` (`created_at`)"
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `set_video_reports` (
                        `id` TEXT NOT NULL,
                        `session_id` TEXT,
                        `logged_set_id` TEXT,
                        `exercise_id` TEXT NOT NULL,
                        `exercise_name` TEXT NOT NULL,
                        `exercise_pattern` TEXT NOT NULL,
                        `local_video_uri` TEXT,
                        `video_deleted` INTEGER NOT NULL,
                        `duration_ms` INTEGER NOT NULL,
                        `analyzed_fps` REAL NOT NULL,
                        `auto_rep_count` INTEGER NOT NULL,
                        `corrected_rep_count` INTEGER,
                        `avg_confidence` REAL NOT NULL,
                        `avg_eccentric_ms` INTEGER,
                        `avg_pause_ms` INTEGER,
                        `avg_concentric_ms` INTEGER,
                        `avg_rom_deg` REAL,
                        `stability_score` REAL,
                        `reps_json` TEXT NOT NULL,
                        `timeline_json` TEXT NOT NULL,
                        `warnings_json` TEXT NOT NULL,
                        `user_note` TEXT,
                        `created_at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_set_video_reports_exercise_id_created_at` ON `set_video_reports` (`exercise_id`, `created_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_set_video_reports_session_id` ON `set_video_reports` (`session_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_set_video_reports_created_at` ON `set_video_reports` (`created_at`)")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE workout_sessions ADD COLUMN excluded_from_stats INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE workout_sessions SET excluded_from_stats = 1 WHERE status = 'ABORTED'")
                db.execSQL(REFRESH_EXCLUDED_WEIGHTS)
            }
        }

        fun build(context: Context): FitDatabase =
            Room.databaseBuilder(context.applicationContext, FitDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .build()
    }
}
