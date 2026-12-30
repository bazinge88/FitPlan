package com.suyi.fit.ui.insights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.suyi.fit.di.AppContainer
import com.suyi.fit.domain.ExerciseLibraryRow
import com.suyi.fit.domain.ExercisePrSummary
import com.suyi.fit.domain.ExerciseTelemetryPoint
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.MuscleGroupVolumeRow
import com.suyi.fit.domain.TrainingInsights
import com.suyi.fit.domain.WeeklyVolumeRow
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 洞察页趋势弹层数据（与记录页 TrendUi 同构，本包内独立定义避免跨包耦合）。 */
data class TrendUi(
    val exerciseId: String,
    val name: String,
    val metric: MetricType,
    val points: List<ExerciseTelemetryPoint> = emptyList(),
    val pr: ExercisePrSummary? = null
)

/** 周容量柱状图的一根柱：缺失周补零后固定 8 根。 */
data class WeeklyVolumeBar(
    val weekStart: String,
    val label: String,
    val volumeKg: Double,
    val sessions: Int,
    val sets: Int,
    val isCurrent: Boolean
)

data class InsightsUiState(
    val loading: Boolean = true,
    val weekly: List<WeeklyVolumeRow> = emptyList(),
    val muscle: List<MuscleGroupVolumeRow> = emptyList(),
    val exercises: List<ExerciseLibraryRow> = emptyList(),
    val searchQuery: String = "",
    val trend: TrendUi? = null,
    val message: String? = null,
    val weeklyBars: List<WeeklyVolumeBar> = emptyList(),
    val trainedWeeks: Int = 0,
    val thisWeekVolumeKg: Double = 0.0,
    val thisWeekSessions: Int = 0,
    val weekStreak: Int = 0
)

/**
 * 洞察页状态机：只做时间窗口换算与 Flow 聚合，不新增任何 DAO 查询。
 * 周容量（近 8 周）/ 部位分布（近 30 天）/ 动作库 / 时间轴（连续周）全部来自已有 TelemetryRepository。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InsightsViewModel(private val container: AppContainer) : ViewModel() {

    private val zone: ZoneId = ZoneId.systemDefault()
    private val currentWeekStart get() = TrainingInsights.weekStartDate(container.clock.wallClockMs(), zone)

    private val _state = MutableStateFlow(InsightsUiState())
    val state: StateFlow<InsightsUiState> = _state.asStateFlow()

    /** 页面可见性闸门：不在洞察页/App 进后台时不跑周容量、部位、动作库与时间轴查询。 */
    private val active = MutableStateFlow(false)

    fun setActive(value: Boolean) {
        active.value = value
    }

    init {
        viewModelScope.launch {
            active
                .flatMapLatest { isActive ->
                    if (!isActive) {
                        emptyFlow()
                    } else {
                        val weeklyFrom = currentWeekStart.minusWeeks(WEEKS_SHOWN - 1L)
                            .atStartOfDay(zone).toInstant().toEpochMilli()
                        container.telemetryRepository.observeWeeklyVolume(weeklyFrom)
                            .catch { raiseMessage("周容量加载失败") }
                    }
                }
                .collect { rows ->
                    _state.update { current ->
                        val bars = buildWeeklyBars(rows)
                        val currentBar = bars.lastOrNull { it.isCurrent }
                        current.copy(
                            loading = false,
                            weekly = rows,
                            weeklyBars = bars,
                            thisWeekVolumeKg = currentBar?.volumeKg ?: 0.0,
                            thisWeekSessions = currentBar?.sessions ?: 0
                        )
                    }
                }
        }
        viewModelScope.launch {
            active
                .flatMapLatest { isActive ->
                    if (!isActive) {
                        emptyFlow()
                    } else {
                        val muscleFrom = LocalDate.now(zone).minusDays(MUSCLE_WINDOW_DAYS - 1)
                            .atStartOfDay(zone).toInstant().toEpochMilli()
                        container.telemetryRepository.observeMuscleGroupVolume(muscleFrom)
                            .catch { raiseMessage("部位分布加载失败") }
                    }
                }
                .collect { rows ->
                    _state.update { it.copy(loading = false, muscle = rows) }
                }
        }
        viewModelScope.launch {
            active
                .flatMapLatest { isActive ->
                    if (!isActive) {
                        emptyFlow()
                    } else {
                        container.telemetryRepository.observeExerciseLibrary()
                            .catch { raiseMessage("动作库加载失败") }
                    }
                }
                .collect { rows ->
                    _state.update { it.copy(loading = false, exercises = rows) }
                }
        }
        viewModelScope.launch {
            active
                .flatMapLatest { isActive ->
                    if (!isActive) {
                        emptyFlow()
                    } else {
                        container.telemetryRepository.observeTrainingWeeks()
                            .catch { raiseMessage("训练记录加载失败") }
                    }
                }
                .collect { rows ->
                    _state.update { current ->
                        val weekStarts = rows.map(LocalDate::parse)
                        current.copy(
                            loading = false,
                            trainedWeeks = weekStarts.size,
                            weekStreak = TrainingInsights.weekStreak(weekStarts, LocalDate.now(zone))
                        )
                    }
                }
        }
    }

    fun updateSearch(query: String) {
        _state.update { it.copy(searchQuery = query.take(SEARCH_LIMIT)) }
    }

    /** 点击动作库 / PR 墙 / 曲线入口：拉取全量曲线点与历史 PR，打开趋势弹层。 */
    fun openExerciseTrend(row: ExerciseLibraryRow) {
        viewModelScope.launch {
            val loaded = runCatching {
                container.telemetryRepository.points(row.exerciseId, 0L) to
                    container.telemetryRepository.prSummary(row.exerciseId)
            }.getOrNull()
            if (loaded == null) {
                _state.update { it.copy(message = "曲线加载失败") }
                return@launch
            }
            _state.update {
                it.copy(
                    trend = TrendUi(
                        exerciseId = row.exerciseId,
                        name = row.name,
                        metric = row.metric,
                        points = loaded.first,
                        pr = loaded.second
                    )
                )
            }
        }
    }

    fun openTrend(row: ExerciseLibraryRow) = openExerciseTrend(row)

    fun closeTrend() {
        _state.update { it.copy(trend = null) }
    }

    fun consumeMessage() {
        _state.update { it.copy(message = null) }
    }

    private fun raiseMessage(message: String) {
        _state.update { it.copy(loading = false, message = message) }
    }

    private fun buildWeeklyBars(rows: List<WeeklyVolumeRow>): List<WeeklyVolumeBar> {
        val byWeek = rows.associateBy { it.weekStart }
        return (WEEKS_SHOWN - 1 downTo 0).map { offset ->
            val monday = currentWeekStart.minusWeeks(offset.toLong())
            val key = monday.toString()
            val row = byWeek[key]
            WeeklyVolumeBar(
                weekStart = key,
                label = String.format(Locale.US, "%02d.%02d", monday.monthValue, monday.dayOfMonth),
                volumeKg = row?.volumeKg ?: 0.0,
                sessions = row?.sessions ?: 0,
                sets = row?.sets ?: 0,
                isCurrent = offset == 0
            )
        }
    }

    companion object {
        const val WEEKS_SHOWN = 8
        const val MUSCLE_WINDOW_DAYS = 30L
        const val SEARCH_LIMIT = 30
    }
}
