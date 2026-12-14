package com.suyi.fit.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.di.AppContainer
import com.suyi.fit.domain.CalendarDay
import com.suyi.fit.domain.ExerciseTelemetryPoint
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.SessionTimelineRow
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TrendUi(
    val exerciseId: String,
    val name: String,
    val metric: MetricType,
    val points: List<ExerciseTelemetryPoint>
)

data class HistoryUiState(
    val loading: Boolean = true,
    val month: YearMonth = YearMonth.now(),
    val calendar: List<CalendarDay> = emptyList(),
    val timeline: List<SessionTimelineRow> = emptyList(),
    val selectedDay: String? = null,
    val expandedSessionId: String? = null,
    val expandedSets: List<LoggedSetEntity> = emptyList(),
    val editingSet: LoggedSetEntity? = null,
    val trend: TrendUi? = null,
    val message: String? = null
)

class HistoryViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val month = _state.value.month
            val start = month.atDay(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val end = month.plusMonths(1).atDay(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
            val calendar = container.telemetryRepository.calendar(start, end)
            val timeline = container.telemetryRepository.timeline(300)
            _state.update { it.copy(loading = false, calendar = calendar, timeline = timeline) }
        }
    }

    fun shiftMonth(delta: Long) {
        _state.update { it.copy(month = it.month.plusMonths(delta), selectedDay = null) }
        refresh()
    }

    fun selectDay(day: String?) {
        _state.update { it.copy(selectedDay = if (it.selectedDay == day) null else day) }
    }

    fun toggleSession(sessionId: String) {
        viewModelScope.launch {
            val current = _state.value
            if (current.expandedSessionId == sessionId) {
                _state.update { it.copy(expandedSessionId = null, expandedSets = emptyList()) }
                return@launch
            }
            val sets = container.telemetryRepository.setsForSession(sessionId)
            _state.update { it.copy(expandedSessionId = sessionId, expandedSets = sets) }
        }
    }

    fun startEdit(set: LoggedSetEntity) = _state.update { it.copy(editingSet = set) }

    fun cancelEdit() = _state.update { it.copy(editingSet = null) }

    fun saveEdit(
        weightKg: Double?,
        reps: Int?,
        durationSec: Int?,
        distanceMeters: Double?
    ) {
        viewModelScope.launch {
            val set = _state.value.editingSet ?: return@launch
            container.sessionRepository.updateSet(
                set.copy(
                    actualWeightKg = weightKg,
                    actualReps = reps,
                    actualDurationSec = durationSec,
                    actualDistanceMeters = distanceMeters
                )
            )
            _state.update { it.copy(editingSet = null, message = "已修正，历史快照同步更新") }
            reloadExpanded()
            refresh()
        }
    }

    fun deleteSet(set: LoggedSetEntity) {
        viewModelScope.launch {
            container.sessionRepository.deleteSet(set.id)
            _state.update { it.copy(editingSet = null, message = "已删除该组") }
            reloadExpanded()
            refresh()
        }
    }

    fun openTrend(set: LoggedSetEntity) {
        viewModelScope.launch {
            val exercise = container.planRepository.exercise(set.exerciseId)
            val points = container.telemetryRepository.points(set.exerciseId, 0L)
            _state.update {
                it.copy(
                    trend = TrendUi(
                        exerciseId = set.exerciseId,
                        name = exercise?.name ?: set.exerciseNameSnapshot,
                        metric = exercise?.primaryMetric ?: set.primaryMetricSnapshot,
                        points = points
                    )
                )
            }
        }
    }

    fun closeTrend() = _state.update { it.copy(trend = null) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    private suspend fun reloadExpanded() {
        val id = _state.value.expandedSessionId ?: return
        val sets = container.telemetryRepository.setsForSession(id)
        _state.update { it.copy(expandedSets = sets) }
    }

    companion object {
        fun todayKey(): String = LocalDate.now().toString()
    }
}
