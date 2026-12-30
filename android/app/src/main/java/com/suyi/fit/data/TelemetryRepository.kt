package com.suyi.fit.data

import com.suyi.fit.data.dao.TelemetryAndHistoryDao
import com.suyi.fit.domain.CalendarDay
import com.suyi.fit.domain.DayLastTrained
import com.suyi.fit.domain.ExerciseLibraryRow
import com.suyi.fit.domain.MuscleGroupVolumeRow
import com.suyi.fit.domain.WeeklyVolumeRow
import com.suyi.fit.domain.ExercisePrSummary
import com.suyi.fit.domain.ExerciseTelemetryPoint
import com.suyi.fit.domain.SessionTimelineRow
import com.suyi.fit.data.entity.LoggedSetEntity
import kotlinx.coroutines.flow.Flow

/** 曲线与历史读模型。DAO 负责 SQL 聚合，这里只做时间窗口换算与 Flow 透传。 */
class TelemetryRepository(private val dao: TelemetryAndHistoryDao) {

    suspend fun points(exerciseId: String, fromMillis: Long): List<ExerciseTelemetryPoint> =
        dao.telemetry(exerciseId, fromMillis)

    suspend fun prSummary(exerciseId: String): ExercisePrSummary = dao.prSummary(exerciseId)

    suspend fun prSummaryExcludingSession(exerciseId: String, excludeSessionId: String): ExercisePrSummary =
        dao.prSummaryExcludingSession(exerciseId, excludeSessionId)

    suspend fun lastSessionSets(exerciseId: String): List<LoggedSetEntity> =
        dao.lastSessionSets(exerciseId)

    suspend fun recentWorkingSets(exerciseId: String, limit: Int = 40): List<LoggedSetEntity> =
        dao.recentWorkingSets(exerciseId, limit)

    suspend fun calendar(fromMillis: Long, toMillis: Long): List<CalendarDay> =
        dao.calendarDays(fromMillis, toMillis)

    fun observeCalendar(fromMillis: Long, toMillis: Long): Flow<List<CalendarDay>> =
        dao.observeCalendarDays(fromMillis, toMillis)

    suspend fun timeline(limit: Int = 200): List<SessionTimelineRow> = dao.timeline(limit)

    fun observeMonthTimeline(fromMillis: Long, toMillis: Long): Flow<List<SessionTimelineRow>> =
        dao.observeMonthTimeline(fromMillis, toMillis)

    fun observeTrainingWeeks(): Flow<List<String>> = dao.observeTrainingWeeks()

    suspend fun setsForSession(sessionId: String): List<LoggedSetEntity> = dao.setsForSession(sessionId)

    fun observeSetsForSession(sessionId: String): Flow<List<LoggedSetEntity>> =
        dao.observeSetsForSession(sessionId)

    fun observeExerciseLibrary(): Flow<List<ExerciseLibraryRow>> =
        dao.observeExerciseLibrary()

    suspend fun updateSet(set: LoggedSetEntity) = dao.updateSet(set)

    // ---- v3 洞察：周容量 / 部位分布 / 最近训练日 ----

    suspend fun weeklyVolume(fromMillis: Long): List<WeeklyVolumeRow> = dao.weeklyVolume(fromMillis)

    fun observeWeeklyVolume(fromMillis: Long): Flow<List<WeeklyVolumeRow>> =
        dao.observeWeeklyVolume(fromMillis)

    suspend fun muscleGroupVolume(fromMillis: Long): List<MuscleGroupVolumeRow> =
        dao.muscleGroupVolume(fromMillis)

    fun observeMuscleGroupVolume(fromMillis: Long): Flow<List<MuscleGroupVolumeRow>> =
        dao.observeMuscleGroupVolume(fromMillis)

    suspend fun lastTrainedByDay(): List<DayLastTrained> = dao.lastTrainedByDay()

    fun observeLastTrainedByDay(): Flow<List<DayLastTrained>> = dao.observeLastTrainedByDay()
}
