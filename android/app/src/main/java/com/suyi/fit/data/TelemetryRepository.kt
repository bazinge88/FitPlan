package com.suyi.fit.data

import com.suyi.fit.data.dao.TelemetryAndHistoryDao
import com.suyi.fit.domain.CalendarDay
import com.suyi.fit.domain.ExerciseLibraryRow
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

    fun observeTimeline(limit: Int = 200): Flow<List<SessionTimelineRow>> = dao.observeTimeline(limit)

    suspend fun setsForSession(sessionId: String): List<LoggedSetEntity> = dao.setsForSession(sessionId)

    fun observeSetsForSession(sessionId: String): Flow<List<LoggedSetEntity>> =
        dao.observeSetsForSession(sessionId)

    fun observeExerciseLibrary(): Flow<List<ExerciseLibraryRow>> =
        dao.observeExerciseLibrary()

    suspend fun updateSet(set: LoggedSetEntity) = dao.updateSet(set)
}
