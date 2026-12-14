package com.suyi.fit.data

import com.suyi.fit.data.dao.TelemetryAndHistoryDao
import com.suyi.fit.domain.CalendarDay
import com.suyi.fit.domain.ExercisePrSummary
import com.suyi.fit.domain.ExerciseTelemetryPoint
import com.suyi.fit.domain.SessionTimelineRow
import com.suyi.fit.data.entity.LoggedSetEntity

/** 曲线与历史读模型。DAO 负责 SQL 聚合，这里只做时间窗口换算。 */
class TelemetryRepository(private val dao: TelemetryAndHistoryDao) {

    suspend fun points(exerciseId: String, fromMillis: Long): List<ExerciseTelemetryPoint> =
        dao.telemetry(exerciseId, fromMillis)

    suspend fun prSummary(exerciseId: String): ExercisePrSummary = dao.prSummary(exerciseId)

    suspend fun lastSessionSets(exerciseId: String): List<LoggedSetEntity> =
        dao.lastSessionSets(exerciseId)

    suspend fun calendar(fromMillis: Long, toMillis: Long): List<CalendarDay> =
        dao.calendarDays(fromMillis, toMillis)

    suspend fun timeline(limit: Int = 200): List<SessionTimelineRow> = dao.timeline(limit)

    suspend fun setsForSession(sessionId: String): List<LoggedSetEntity> = dao.setsForSession(sessionId)

    suspend fun updateSet(set: LoggedSetEntity) = dao.updateSet(set)
}
