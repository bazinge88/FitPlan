package com.suyi.fit.ui.workout

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.suyi.fit.data.backup.ImportReport
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.di.AppContainer
import com.suyi.fit.domain.ExercisePrSummary
import com.suyi.fit.domain.ExerciseTelemetryPoint
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.SessionStatus
import com.suyi.fit.domain.fsm.ExecutionState
import com.suyi.fit.domain.fsm.FsmEvent
import com.suyi.fit.domain.fsm.SetDraft
import com.suyi.fit.domain.fsm.WorkoutFsm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PeekUi(
    val exerciseId: String,
    val exerciseName: String,
    val metric: MetricType,
    val points: List<ExerciseTelemetryPoint>,
    val pr: ExercisePrSummary,
    val lastSets: List<LoggedSetEntity>
)

data class WorkoutUiState(
    val loading: Boolean = true,
    val days: List<PlanDay> = emptyList(),
    val execution: ExecutionState? = null,
    val resumeBanner: Boolean = false,
    val message: String? = null,
    val lastLogged: SetDraft? = null,
    val switchSheetOpen: Boolean = false,
    val peek: PeekUi? = null
)

/**
 * 训练执行唯一入口。所有写操作都走 SessionRepository 的原子事务，
 * UI 只消费不可变 StateFlow，不持有可变业务状态。
 */
class WorkoutViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(WorkoutUiState())
    val state: StateFlow<WorkoutUiState> = _state.asStateFlow()

    val clock = container.clock

    init {
        viewModelScope.launch {
            container.planRepository.observeDays().collect { days ->
                _state.update { it.copy(days = days) }
            }
        }
        viewModelScope.launch {
            container.seedJob.await()
            val restored = container.sessionRepository.restore()
            _state.update {
                it.copy(
                    loading = false,
                    execution = restored,
                    // 仅"挂起"才需要恢复横幅；进行中的会话直接续上，少一次点击
                    resumeBanner = restored != null && restored.status == SessionStatus.PAUSED
                )
            }
        }
    }

    fun startDay(dayId: String) {
        viewModelScope.launch {
            val current = _state.value.execution
            if (current != null) {
                switchDay(dayId, suspendCurrent = false)
                return@launch
            }
            val execution = container.sessionRepository.newSession(dayId)
            if (execution == null) {
                _state.update { it.copy(message = "训练日不存在") }
                return@launch
            }
            container.haptics.confirm()
            _state.update { it.copy(execution = execution, resumeBanner = false) }
        }
    }

    fun resumeSession() {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val now = clock.wallClockMs()
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.Resume(now))
            _state.update { it.copy(execution = transition.state, resumeBanner = false) }
        }
    }

    /** 从暂停态继续（与恢复横幅共用同一条状态迁移）。 */
    fun continueSession() = resumeSession()

    fun pauseSession() {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.Pause(clock.wallClockMs()))
            _state.update { it.copy(execution = transition.state, message = "已挂起，可随时恢复") }
        }
    }

    fun abortSession() {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.Abort(clock.wallClockMs()))
            _state.update { it.copy(execution = null, message = "已结束本次训练") }
        }
    }

    fun finishSessionManually() {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.Abort(clock.wallClockMs()))
            _state.update { it.copy(execution = null, message = "已收工，进入历史") }
        }
    }

    fun completeSet(
        weightKg: Double?,
        reps: Int?,
        durationSec: Int?,
        distanceMeters: Double?
    ) {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val action = WorkoutFsm.Action.CompleteSet(
                weightKg = weightKg,
                reps = reps,
                durationSec = durationSec,
                distanceMeters = distanceMeters,
                elapsedNow = clock.elapsedRealtimeMs(),
                wallNow = clock.wallClockMs()
            )
            val transition = container.sessionRepository.handle(current, action)
            if (transition.state == current) return@launch
            container.haptics.confirm()
            val finished = transition.event is FsmEvent.SessionFinished
            _state.update {
                it.copy(
                    execution = if (finished) null else transition.state,
                    lastLogged = transition.draft,
                    message = if (finished) "训练完成，已写入历史" else null
                )
            }
        }
    }

    fun adjustRest(deltaSec: Int) {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val transition = container.sessionRepository.handle(
                current,
                WorkoutFsm.Action.AdjustRest(deltaSec, clock.elapsedRealtimeMs(), clock.wallClockMs())
            )
            _state.update { it.copy(execution = transition.state) }
            container.haptics.tick()
        }
    }

    fun skipRest() {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.SkipRest)
            _state.update { it.copy(execution = transition.state) }
        }
    }

    fun onRestElapsed() {
        container.haptics.restFinished()
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.SkipRest)
            _state.update { it.copy(execution = transition.state) }
        }
    }

    fun addExtraRound() {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.AddExtraRound)
            _state.update { it.copy(execution = transition.state) }
            container.haptics.tick()
        }
    }

    fun finishBlockNow() {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val transition = container.sessionRepository.handle(
                current,
                WorkoutFsm.Action.FinishBlockNow(clock.elapsedRealtimeMs(), clock.wallClockMs())
            )
            val finished = transition.event is FsmEvent.SessionFinished
            _state.update {
                it.copy(
                    execution = if (finished) null else transition.state,
                    message = if (finished) "训练完成，已写入历史" else null
                )
            }
            if (finished) container.haptics.confirm() else container.haptics.tick()
        }
    }

    fun openSwitchSheet() = _state.update { it.copy(switchSheetOpen = true) }

    fun closeSwitchSheet() = _state.update { it.copy(switchSheetOpen = false) }

    fun jumpToBlock(blockId: String) {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.JumpToBlock(blockId))
            _state.update { it.copy(execution = transition.state, switchSheetOpen = false) }
            container.haptics.tick()
        }
    }

    /** 跨日切换：挂起 or 结束，二选一，全程幂等。 */
    fun switchDay(dayId: String, suspendCurrent: Boolean) {
        viewModelScope.launch {
            val execution = container.sessionRepository.switchDay(
                current = _state.value.execution,
                newDayId = dayId,
                suspendCurrent = suspendCurrent
            )
            _state.update {
                it.copy(
                    execution = execution,
                    switchSheetOpen = false,
                    resumeBanner = false,
                    message = if (suspendCurrent) "已挂起原训练并切换到新训练日" else "已结束原训练并开始新训练日"
                )
            }
        }
    }

    fun openPeek(exerciseId: String) {
        viewModelScope.launch {
            val exercise = container.planRepository.exercise(exerciseId)
            val points = container.telemetryRepository.points(exerciseId, 0L)
            val pr = container.telemetryRepository.prSummary(exerciseId)
            val lastSets = container.telemetryRepository.lastSessionSets(exerciseId)
            _state.update {
                it.copy(
                    peek = PeekUi(
                        exerciseId = exerciseId,
                        exerciseName = exercise?.name ?: "动作",
                        metric = exercise?.primaryMetric ?: MetricType.WEIGHT_REPS,
                        points = points,
                        pr = pr,
                        lastSets = lastSets
                    )
                )
            }
            container.haptics.tick()
        }
    }

    fun closePeek() = _state.update { it.copy(peek = null) }

    fun latestWeightFor(exerciseId: String): Double? = _state.value.days
        .flatMap { day -> day.blocks }
        .flatMap { block -> block.slots }
        .firstOrNull { it.exerciseId == exerciseId }
        ?.let { it.targetWeightKg ?: it.latestWeightKg }

    fun importFrom(uri: Uri) {
        viewModelScope.launch {
            val report = container.backupService.importFrom(uri)
            _state.update { it.copy(message = report.summary) }
            if (report.success) {
                val restored = container.sessionRepository.restore()
                _state.update { it.copy(execution = restored) }
            }
        }
    }

    fun exportTo(uri: Uri) {
        viewModelScope.launch {
            val result = container.backupService.exportTo(uri)
            _state.update {
                it.copy(message = if (result.isSuccess) "备份已导出" else "导出失败：" + (result.exceptionOrNull()?.message ?: ""))
            }
        }
    }

    fun editSlotWeight(slotId: String, weightKg: Double?) {
        viewModelScope.launch {
            container.planRepository.updateSlotWeight(slotId, weightKg)
            container.haptics.tick()
        }
    }

    fun editBlockRounds(blockId: String, min: Int, max: Int) {
        viewModelScope.launch {
            container.planRepository.updateBlockRounds(blockId, min, max)
            container.haptics.tick()
        }
    }

    fun addCustomExercise(blockId: String, name: String, metric: MetricType, weightKg: Double?) {
        viewModelScope.launch {
            container.planRepository.addCustomSlot(blockId, name, metric, weightKg)
            _state.update { it.copy(message = "已加入模板：" + name) }
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

}
