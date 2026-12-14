package com.suyi.fit.ui.history

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.di.AppContainer
import com.suyi.fit.domain.CalendarDay
import com.suyi.fit.domain.ExerciseLibraryRow
import com.suyi.fit.domain.ExercisePrSummary
import com.suyi.fit.domain.ExerciseTelemetryPoint
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.SessionTimelineRow
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class HistorySubTab { LOGS, EXERCISES }

data class TrendUi(
    val exerciseId: String,
    val name: String,
    val metric: MetricType,
    val points: List<ExerciseTelemetryPoint>,
    val pr: ExercisePrSummary? = null
)

data class HistoryUiState(
    val loading: Boolean = true,
    val subTab: HistorySubTab = HistorySubTab.LOGS,
    val month: YearMonth = YearMonth.now(),
    val calendar: List<CalendarDay> = emptyList(),
    val timeline: List<SessionTimelineRow> = emptyList(),
    val exercises: List<ExerciseLibraryRow> = emptyList(),
    val searchQuery: String = "",
    val selectedDay: String? = null,
    val expandedSessionId: String? = null,
    val expandedSets: List<LoggedSetEntity> = emptyList(),
    val editingSet: LoggedSetEntity? = null,
    val trend: TrendUi? = null,
    val message: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            _state.map { it.month }
                .distinctUntilChanged()
                .flatMapLatest { month ->
                    val start = month.atDay(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    val end = month.plusMonths(1).atDay(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
                    container.telemetryRepository.observeCalendar(start, end)
                }
                .collect { calendar ->
                    _state.update { it.copy(loading = false, calendar = calendar) }
                }
        }
        viewModelScope.launch {
            container.telemetryRepository.observeTimeline(300).collect { timeline ->
                _state.update { it.copy(loading = false, timeline = timeline) }
            }
        }
        viewModelScope.launch {
            _state.map { it.expandedSessionId }
                .distinctUntilChanged()
                .flatMapLatest { sessionId ->
                    if (sessionId == null) flowOf(emptyList())
                    else container.telemetryRepository.observeSetsForSession(sessionId)
                }
                .collect { sets ->
                    _state.update { it.copy(expandedSets = sets) }
                }
        }
        viewModelScope.launch {
            container.telemetryRepository.observeExerciseLibrary().collect { rows ->
                _state.update { it.copy(exercises = rows) }
            }
        }
    }

    fun selectSubTab(tab: HistorySubTab) = _state.update { it.copy(subTab = tab) }

    fun updateSearch(query: String) = _state.update { it.copy(searchQuery = query.take(30)) }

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
    }

    fun selectDay(day: String?) {
        _state.update { it.copy(selectedDay = if (it.selectedDay == day) null else day) }
    }

    fun toggleSession(sessionId: String) {
        _state.update { current ->
            if (current.expandedSessionId == sessionId) {
                current.copy(expandedSessionId = null, expandedSets = emptyList())
            } else {
                current.copy(expandedSessionId = sessionId)
            }
        }
    }

    fun startEdit(set: LoggedSetEntity) = _state.update { it.copy(editingSet = set) }

    fun cancelEdit() = _state.update { it.copy(editingSet = null) }

    fun saveEdit(
        weightKg: Double?,
        reps: Int?,
        durationSec: Int?,
        distanceMeters: Double?,
        isWarmup: Boolean
    ) {
        viewModelScope.launch {
            val set = _state.value.editingSet ?: return@launch
            container.sessionRepository.updateSet(
                set.copy(
                    actualWeightKg = weightKg,
                    actualReps = reps,
                    actualDurationSec = durationSec,
                    actualDistanceMeters = distanceMeters,
                    isWarmup = isWarmup
                )
            )
            _state.update { it.copy(editingSet = null, message = "已修正，历史快照同步更新") }
        }
    }

    fun deleteSet(set: LoggedSetEntity) {
        viewModelScope.launch {
            container.sessionRepository.deleteSet(set.id)
            _state.update { it.copy(editingSet = null, message = "已删除该组") }
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            container.sessionRepository.deleteSession(sessionId)
            _state.update {
                it.copy(
                    expandedSessionId = if (it.expandedSessionId == sessionId) null else it.expandedSessionId,
                    message = "已删除该次训练记录"
                )
            }
        }
    }

    fun openTrend(set: LoggedSetEntity) {
        viewModelScope.launch {
            val exercise = container.planRepository.exercise(set.exerciseId)
            val points = container.telemetryRepository.points(set.exerciseId, 0L)
            val pr = container.telemetryRepository.prSummary(set.exerciseId)
            _state.update {
                it.copy(
                    trend = TrendUi(
                        exerciseId = set.exerciseId,
                        name = exercise?.name ?: set.exerciseNameSnapshot,
                        metric = exercise?.primaryMetric ?: set.primaryMetricSnapshot,
                        points = points,
                        pr = pr
                    )
                )
            }
        }
    }

    fun openExerciseTrend(row: ExerciseLibraryRow) {
        viewModelScope.launch {
            val points = container.telemetryRepository.points(row.exerciseId, 0L)
            val pr = container.telemetryRepository.prSummary(row.exerciseId)
            _state.update {
                it.copy(
                    trend = TrendUi(
                        exerciseId = row.exerciseId,
                        name = row.name,
                        metric = row.metric,
                        points = points,
                        pr = pr
                    )
                )
            }
        }
    }

    fun exportMarkdownTo(uri: Uri) {
        viewModelScope.launch {
            val result = container.backupService.exportMarkdownTo(uri)
            _state.update {
                it.copy(
                    message = if (result.isSuccess) "Markdown 日志已导出" else "导出失败：" + (result.exceptionOrNull()?.message ?: "")
                )
            }
        }
    }

    fun closeTrend() = _state.update { it.copy(trend = null) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    companion object {
        fun todayKey(): String = LocalDate.now().toString()
    }
}
