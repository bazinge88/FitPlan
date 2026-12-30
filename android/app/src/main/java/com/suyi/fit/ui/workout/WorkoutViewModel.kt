package com.suyi.fit.ui.workout

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.suyi.fit.data.FitnessSettings
import com.suyi.fit.data.LoggedReceipt
import com.suyi.fit.data.backup.ImportReport
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.di.AppContainer
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.DaySuggestion
import com.suyi.fit.domain.ExercisePrSummary
import com.suyi.fit.domain.ExerciseTelemetryPoint
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.NextDayAdvisor
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.SessionStatus
import com.suyi.fit.domain.TrainingInsights
import com.suyi.fit.domain.WeightRecommendation
import com.suyi.fit.domain.WeightRecommender
import com.suyi.fit.domain.fsm.ExecutionState
import com.suyi.fit.domain.fsm.FsmEvent
import com.suyi.fit.domain.fsm.SetDraft
import com.suyi.fit.domain.fsm.WorkoutFsm
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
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

/** 等长计时器提升至 ViewModel：切 Tab 或查看曲线不丢进度，且单调时钟派生。 */
data class IsometricTimerState(
    val slotId: String = "",
    val running: Boolean = false,
    val startedElapsedMs: Long = 0L,
    val accumulatedMs: Long = 0L,
    val targetAlerted: Boolean = false
) {
    fun currentElapsedMs(elapsedNow: Long): Long =
        if (running) (accumulatedMs + (elapsedNow - startedElapsedMs)).coerceAtLeast(0L)
        else accumulatedMs
}

data class SessionPrHit(
    val exerciseName: String,
    val detail: String
)

sealed interface SessionUndoEntry {
    val summary: String
    data class LoggedSet(val receipt: LoggedReceipt) : SessionUndoEntry {
        override val summary: String get() = receipt.summary
    }
    data class StateSnapshot(val previousState: ExecutionState, override val summary: String) : SessionUndoEntry
}

data class SessionSummaryUi(
    val dayTitle: String,
    val durationMinutes: Long,
    val workingSets: Int,
    val warmupSets: Int,
    val totalVolumeKg: Double,
    val prs: List<SessionPrHit>,
    /** v3：完赛战报里建议的下一次训练日（如 "腿部 A · 已隔 3 天没练"）。 */
    val nextSuggestion: String? = null
)

data class WorkoutUiState(
    val loading: Boolean = true,
    val days: List<PlanDay> = emptyList(),
    val allExercises: List<ExerciseMasterEntity> = emptyList(),
    val execution: ExecutionState? = null,
    val resumeBanner: Boolean = false,
    val message: String? = null,
    val lastLogged: SetDraft? = null,
    val undoReceipt: LoggedReceipt? = null,
    val undoEntry: SessionUndoEntry? = null,
    val lastHint: String? = null,
    val weightRecommendation: WeightRecommendation? = null,
    val isoTimer: IsometricTimerState = IsometricTimerState(),
    val keepScreenOn: Boolean = false,
    val summary: SessionSummaryUi? = null,
    val switchSheetOpen: Boolean = false,
    val peek: PeekUi? = null,
    // ---- v3：首页仪表盘 / 设置 / 洞察 ----
    val settings: FitnessSettings = FitnessSettings(),
    val lastTrainedByDay: Map<String, Long> = emptyMap(),
    val suggestion: DaySuggestion? = null,
    val weekSessions: Int = 0,
    val weekVolumeKg: Double = 0.0,
    val weekStreak: Int = 0,
    val prHint: String? = null
)

/**
 * 训练执行唯一入口。所有写操作都走 SessionRepository 的原子事务，
 * UI 只消费不可变 StateFlow，不持有可变业务状态。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(WorkoutUiState())
    val state: StateFlow<WorkoutUiState> = _state.asStateFlow()

    val clock = container.clock

    /** 页面可见性闸门：不可见时停止首页遥测订阅，避免后台/切 Tab 时跑 SQL。 */
    private val active = MutableStateFlow(false)

    fun setActive(value: Boolean) {
        active.value = value
    }

    private val homeTelemetryActive =
        combine(active, _state.map { it.execution == null }.distinctUntilChanged()) { isActive, onHome ->
            isActive && onHome
        }.distinctUntilChanged()

    init {
        viewModelScope.launch {
            container.planRepository.observeDays().collect { days ->
                _state.update { it.copy(days = days) }
                refreshSuggestion()
            }
        }
        // v3：本地设置（周目标 / 杆重 / 片组 / 默认常亮）驱动首页与执行页
        viewModelScope.launch {
            var initialized = false
            container.settingsRepository.settings.collect { settings ->
                _state.update { ui ->
                    ui.copy(
                        settings = settings,
                        keepScreenOn = if (initialized) ui.keepScreenOn else settings.keepScreenOnByDefault
                    )
                }
                initialized = true
            }
        }
        // v3：每个训练日最近一次训练时间 → 今日建议 + 训练日卡片"上次训练"
        // 只在首页可见时订阅：执行页/切 Tab/进后台均不跑这段查询。
        viewModelScope.launch {
            homeTelemetryActive
                .flatMapLatest { onHome ->
                    if (onHome) container.telemetryRepository.observeLastTrainedByDay() else emptyFlow()
                }
                .collect { rows ->
                    val map = rows.associate { it.dayId to it.lastAt }
                    _state.update { it.copy(lastTrainedByDay = map) }
                    refreshSuggestion()
                }
        }
        // v3：本周训练次数 / 本周容量 / 连续训练周（首页目标环）
        viewModelScope.launch {
            homeTelemetryActive
                .flatMapLatest { onHome ->
                    if (!onHome) return@flatMapLatest emptyFlow()
                    val now = clock.wallClockMs()
                    val start = TrainingInsights.weekStartDate(now)
                    combine(
                        container.telemetryRepository.observeWeeklyVolume(TrainingInsights.weekStartMs(now)),
                        container.telemetryRepository.observeTrainingWeeks()
                    ) { rows, weeks ->
                        rows.firstOrNull { it.weekStart == start.toString() } to
                            TrainingInsights.weekStreak(weeks.map(java.time.LocalDate::parse), start)
                    }
                }
                .collect { (week, streak) ->
                    _state.update {
                        it.copy(weekSessions = week?.sessions ?: 0, weekVolumeKg = week?.volumeKg ?: 0.0,
                            weekStreak = streak)
                    }
                }
        }
        viewModelScope.launch {
            container.planRepository.observeExercises().collect { exercises ->
                _state.update { it.copy(allExercises = exercises) }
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
        // 自动刷新当前动作的"智能负重推荐"与"上次历史战绩"（一次查询同时驱动，不把本次刚打的组误当成"上次"）
        viewModelScope.launch {
            _state.map { ui ->
                val exec = ui.execution
                val slot = exec?.currentSlot
                val block = exec?.currentBlock
                if (exec == null || slot == null || block == null) null
                else SlotRecommendationKey(
                    sessionId = exec.sessionId,
                    blockId = block.id,
                    slotId = slot.id,
                    exerciseId = slot.exerciseId,
                    totalSetsLogged = exec.totalSetsLogged
                )
            }
                .distinctUntilChanged()
                .collectLatest { key ->
                    if (key == null) {
                        _state.update { it.copy(lastHint = null, weightRecommendation = null, prHint = null) }
                    } else {
                        val exec = _state.value.execution ?: return@collectLatest
                        val slot = exec.currentSlot ?: return@collectLatest
                        val block = exec.currentBlock ?: return@collectLatest
                        val recentDesc = container.telemetryRepository.recentWorkingSets(key.exerciseId, limit = 40)
                        val currentSets = container.sessionRepository.setsForSession(key.sessionId)
                            .filter { !it.isWarmup && it.exerciseId == key.exerciseId }
                        val (_, historySessions) = WeightRecommender.partitionBySession(
                            recentWorkingSetsDesc = recentDesc,
                            currentSessionId = key.sessionId
                        )
                        val rec = WeightRecommender.recommend(
                            slot = slot,
                            block = block,
                            currentSessionSets = currentSets,
                            historySessions = historySessions,
                            nowWallMs = clock.wallClockMs()
                        )
                        val hint = formatLastHint(historySessions.firstOrNull().orEmpty())
                        val pr = container.telemetryRepository.prSummary(key.exerciseId)
                        _state.update {
                            it.copy(
                                lastHint = hint,
                                weightRecommendation = rec,
                                prHint = formatPrHint(pr, slot.metric)
                            )
                        }
                    }
                }
        }
    }

    // 同一个游标上的写操作互斥。提交期间的重复点击不能排队写到下一组。
    private val sessionLock = Mutex()
    private val undoStack = ArrayDeque<SessionUndoEntry>()

    private fun pushUndo(entry: SessionUndoEntry) {
        if (undoStack.size >= 15) undoStack.removeFirst()
        undoStack.addLast(entry)
    }

    private fun clearUndoStack() {
        undoStack.clear()
    }

    private fun writeSession(waitForWrite: Boolean = false, work: suspend () -> Unit) =
        viewModelScope.launch {
            if (waitForWrite) sessionLock.lock() else if (!sessionLock.tryLock()) return@launch
            try {
                work()
            } catch (e: android.database.sqlite.SQLiteException) {
                _state.update { it.copy(message = "训练数据写入失败，请检查存储空间并重试") }
            } finally {
                sessionLock.unlock()
            }
        }

    fun startDay(dayId: String) {
        writeSession {
            val current = _state.value.execution
            if (current != null) return@writeSession
            val execution = container.sessionRepository.newSession(dayId)
            if (execution == null) {
                _state.update { it.copy(message = "训练日不存在") }
                return@writeSession
            }
            container.haptics.confirm()
            _state.update { it.copy(execution = execution, lastLogged = null, weightRecommendation = null, resumeBanner = false, keepScreenOn = it.settings.keepScreenOnByDefault) }
        }
    }

    fun resumeSession() {
        writeSession {
            val current = _state.value.execution ?: return@writeSession
            val now = clock.wallClockMs()
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.Resume(now))
            _state.update { it.copy(execution = transition.state, resumeBanner = false) }
        }
    }

    fun pauseSession() {
        writeSession {
            val current = _state.value.execution ?: return@writeSession
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.Pause(clock.wallClockMs()))
            clearUndoStack()
            _state.update { it.copy(execution = transition.state, undoReceipt = null, undoEntry = null, message = "已挂起，可随时恢复") }
        }
    }

    fun abortSession() {
        writeSession {
            val current = _state.value.execution ?: return@writeSession
            container.sessionRepository.handle(current, WorkoutFsm.Action.Abort(clock.wallClockMs()))
            clearUndoStack()
            _state.update {
                it.copy(
                    execution = null,
                    undoReceipt = null,
                    undoEntry = null,
                    isoTimer = IsometricTimerState(),
                    message = if (current.totalSetsLogged > 0) "已保留测试记录，不计入统计与 AI" else "本次训练已结束"
                )
            }
        }
    }

    /** 提前收工：已打卡至少 1 组时按 COMPLETED 归档并生成完赛战报。 */
    fun finishSessionManually() {
        writeSession {
            val current = _state.value.execution ?: return@writeSession
            val now = clock.wallClockMs()
            container.sessionRepository.handle(current, WorkoutFsm.Action.FinishEarly(now))
            clearUndoStack()
            container.haptics.confirm()
            val summary = buildSessionSummary(current.sessionId, current.dayTitle, current.startedAt, now)
            _state.update {
                it.copy(
                    execution = null,
                    undoReceipt = null,
                    undoEntry = null,
                    isoTimer = IsometricTimerState(),
                    summary = summary
                )
            }
        }
    }

    private var lastCompletionMs: Long? = null

    fun completeSet(
        weightKg: Double?,
        reps: Int?,
        durationSec: Int?,
        distanceMeters: Double?,
        isWarmup: Boolean = false,
        rpe: Int? = null
    ) = writeSession {
            val current = _state.value.execution ?: return@writeSession
            val now = clock.elapsedRealtimeMs()
            if (lastCompletionMs?.let { now - it in 0L..449L } == true) return@writeSession
            val nowWall = clock.wallClockMs()
            val action = WorkoutFsm.Action.CompleteSet(
                weightKg = weightKg,
                reps = reps,
                durationSec = durationSec,
                distanceMeters = distanceMeters,
                elapsedNow = clock.elapsedRealtimeMs(),
                wallNow = nowWall,
                isWarmup = isWarmup,
                rpe = rpe
            )
            val result = container.sessionRepository.handleWithReceipt(current, action)
            val transition = result.transition
            if (transition.state == current && transition.draft == null) return@writeSession
            lastCompletionMs = now
            container.haptics.confirm()
            val finished = transition.event is FsmEvent.SessionFinished
            val summary = if (finished) {
                buildSessionSummary(current.sessionId, current.dayTitle, current.startedAt, transition.state.finishedAt ?: nowWall)
            } else null
            if (finished) {
                clearUndoStack()
            } else {
                result.receipt?.let { pushUndo(SessionUndoEntry.LoggedSet(it)) }
            }
            val topUndo = if (finished) null else undoStack.lastOrNull()
            _state.update {
                it.copy(
                    execution = if (finished) null else transition.state,
                    lastLogged = transition.draft,
                    undoReceipt = if (finished) null else result.receipt,
                    undoEntry = topUndo,
                    isoTimer = IsometricTimerState(),
                    summary = summary ?: it.summary,
                    message = if (isWarmup) "已记录热身组（不计入容量与 PR）" else null
                )
            }
        }

    fun undoLastSet() = undoLastAction()

    fun undoLastAction() = writeSession {
        val entry = undoStack.removeLastOrNull()
            ?: _state.value.undoReceipt?.let { SessionUndoEntry.LoggedSet(it) }
            ?: return@writeSession
        val restored = when (entry) {
            is SessionUndoEntry.LoggedSet -> container.sessionRepository.undoLastSet(entry.receipt)
            is SessionUndoEntry.StateSnapshot -> container.sessionRepository.restoreSnapshot(entry.previousState)
        }
        lastCompletionMs = null
        container.haptics.soft()
        val nextTop = undoStack.lastOrNull()
        _state.update {
            it.copy(
                execution = restored,
                lastLogged = null,
                undoReceipt = (nextTop as? SessionUndoEntry.LoggedSet)?.receipt,
                undoEntry = nextTop,
                isoTimer = IsometricTimerState(),
                message = "已撤销：" + entry.summary
            )
        }
    }

    fun toggleKeepScreenOn() {
        _state.update { it.copy(keepScreenOn = !it.keepScreenOn) }
        container.haptics.tick()
    }

    fun dismissSummary() = _state.update { it.copy(summary = null) }

    // ---- 等长计时器（单调时钟驱动，切 Tab 不丢状态） ----

    fun toggleIsoTimer(slotId: String) {
        val now = clock.elapsedRealtimeMs()
        _state.update { ui ->
            val timer = if (ui.isoTimer.slotId == slotId) ui.isoTimer else IsometricTimerState(slotId = slotId)
            val next = if (timer.running) {
                timer.copy(
                    running = false,
                    accumulatedMs = timer.currentElapsedMs(now)
                )
            } else {
                timer.copy(
                    slotId = slotId,
                    running = true,
                    startedElapsedMs = now
                )
            }
            ui.copy(isoTimer = next)
        }
        container.haptics.tick()
    }

    fun resetIsoTimer(slotId: String) {
        _state.update { it.copy(isoTimer = IsometricTimerState(slotId = slotId)) }
        container.haptics.soft()
    }

    fun adjustIsoSeconds(slotId: String, deltaSec: Int) {
        _state.update { ui ->
            val timer = if (ui.isoTimer.slotId == slotId) ui.isoTimer else IsometricTimerState(slotId = slotId)
            if (timer.running) return@update ui
            val nextMs = (timer.accumulatedMs + deltaSec * 1_000L).coerceIn(0L, Invariants.MAX_DURATION_SEC * 1_000L)
            ui.copy(isoTimer = timer.copy(accumulatedMs = nextMs, targetAlerted = false))
        }
        container.haptics.tick()
    }

    fun setIsoSeconds(slotId: String, seconds: Int) {
        val clamped = seconds.coerceIn(0, Invariants.MAX_DURATION_SEC)
        _state.update {
            it.copy(
                isoTimer = IsometricTimerState(
                    slotId = slotId,
                    running = false,
                    accumulatedMs = clamped * 1_000L,
                    targetAlerted = false
                )
            )
        }
        container.haptics.tick()
    }

    fun onIsoTargetReached(slotId: String) {
        val current = _state.value.isoTimer
        if (current.slotId != slotId || !current.running || current.targetAlerted) return
        _state.update { it.copy(isoTimer = it.isoTimer.copy(targetAlerted = true)) }
        container.haptics.restFinished()
    }

    fun adjustRest(deltaSec: Int) = writeSession {
            val current = _state.value.execution ?: return@writeSession
            val transition = container.sessionRepository.handle(
                current,
                WorkoutFsm.Action.AdjustRest(deltaSec, clock.elapsedRealtimeMs(), clock.wallClockMs())
            )
            _state.update { it.copy(execution = transition.state) }
            container.haptics.tick()
        }

    fun skipRest() = writeSession {
            val current = _state.value.execution ?: return@writeSession
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.SkipRest)
            _state.update { it.copy(execution = transition.state) }
        }

    fun onRestElapsed(): kotlinx.coroutines.Job? {
        val rest = _state.value.execution?.rest ?: return null
        return writeSession(waitForWrite = true) {
            val current = _state.value.execution ?: return@writeSession
            if (current.rest != rest || rest.remainingMs(clock.elapsedRealtimeMs(), clock.wallClockMs()) > 0) return@writeSession
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.SkipRest)
            _state.update { it.copy(execution = transition.state) }
            container.haptics.restFinished()
        }
    }

    fun addExtraRound(): kotlinx.coroutines.Job = writeSession {
        val current = _state.value.execution ?: return@writeSession
        val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.AddExtraRound)
        val entry = SessionUndoEntry.StateSnapshot(current, "临时加 1 组")
        pushUndo(entry)
        _state.update {
            it.copy(
                execution = transition.state,
                undoReceipt = null,
                undoEntry = entry
            )
        }
        container.haptics.tick()
    }

    fun finishBlockNow(): kotlinx.coroutines.Job = writeSession {
        val current = _state.value.execution ?: return@writeSession
        val nowWall = clock.wallClockMs()
        val blockName = current.currentSlot?.name ?: current.currentBlock?.typeLabel ?: "当前动作"
        val transition = container.sessionRepository.handle(
            current,
            WorkoutFsm.Action.FinishBlockNow(clock.elapsedRealtimeMs(), nowWall)
        )
        val finished = transition.event is FsmEvent.SessionFinished
        val summary = if (finished) {
            buildSessionSummary(current.sessionId, current.dayTitle, current.startedAt, transition.state.finishedAt ?: nowWall)
        } else null
        if (finished) clearUndoStack()
        val entry = if (finished) null else SessionUndoEntry.StateSnapshot(current, "提前结束 $blockName")
        if (entry != null) pushUndo(entry)
        _state.update {
            it.copy(
                execution = if (finished) null else transition.state,
                undoReceipt = null,
                undoEntry = entry,
                isoTimer = IsometricTimerState(),
                summary = summary ?: it.summary
            )
        }
        if (finished) container.haptics.confirm() else container.haptics.tick()
    }

    fun skipCurrentSet(): kotlinx.coroutines.Job = writeSession {
        val current = _state.value.execution ?: return@writeSession
        val slotName = current.currentSlot?.name ?: "当前组"
        val nowWall = clock.wallClockMs()
        val transition = container.sessionRepository.handle(
            current,
            WorkoutFsm.Action.SkipCurrentSet(clock.elapsedRealtimeMs(), nowWall)
        )
        val finished = transition.event is FsmEvent.SessionFinished
        val summary = if (finished) {
            buildSessionSummary(current.sessionId, current.dayTitle, current.startedAt, transition.state.finishedAt ?: nowWall)
        } else null
        if (finished) clearUndoStack()
        val entry = if (finished) null else SessionUndoEntry.StateSnapshot(current, "跳过 $slotName 第${current.roundIndex + 1}组")
        if (entry != null) pushUndo(entry)
        _state.update {
            it.copy(
                execution = if (finished) null else transition.state,
                undoReceipt = null,
                undoEntry = entry,
                isoTimer = IsometricTimerState(),
                summary = summary ?: it.summary,
                message = if (finished) null else "已跳过本组（未计入容量与完成数）"
            )
        }
        container.haptics.soft()
    }

    fun skipBlock(blockId: String): kotlinx.coroutines.Job = writeSession {
        val current = _state.value.execution ?: return@writeSession
        val block = current.blocks.firstOrNull { it.id == blockId } ?: return@writeSession
        val blockName = block.slots.firstOrNull()?.name ?: block.typeLabel
        val transition = container.sessionRepository.handle(
            current,
            WorkoutFsm.Action.SkipBlock(blockId, clock.wallClockMs())
        )
        val entry = SessionUndoEntry.StateSnapshot(current, "跳过 $blockName")
        pushUndo(entry)
        _state.update {
            it.copy(
                execution = transition.state,
                undoReceipt = null,
                undoEntry = entry,
                isoTimer = IsometricTimerState(),
                switchSheetOpen = false,
                message = "已跳过 $blockName，可在切换组合中随时恢复"
            )
        }
        container.haptics.soft()
    }

    fun resumeFirstSkippedBlock(): kotlinx.coroutines.Job = writeSession {
        val current = _state.value.execution ?: return@writeSession
        val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.ResumeFirstSkippedBlock)
        _state.update {
            it.copy(
                execution = transition.state,
                undoReceipt = null,
                isoTimer = IsometricTimerState()
            )
        }
        container.haptics.tick()
    }

    fun addTargetRounds(blockId: String, delta: Int, syncTemplate: Boolean = false): kotlinx.coroutines.Job = writeSession {
        val current = _state.value.execution ?: return@writeSession
        val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.AddTargetRounds(blockId, delta))
        if (transition.state == current) return@writeSession
        val updatedBlock = transition.state.blocks.firstOrNull { it.id == blockId }
        if (syncTemplate && updatedBlock != null) {
            container.planRepository.updateBlockRounds(blockId, updatedBlock.roundsMin, updatedBlock.roundsMax)
        }
        val entry = SessionUndoEntry.StateSnapshot(current, "加 $delta 组")
        pushUndo(entry)
        _state.update {
            it.copy(
                execution = transition.state,
                undoReceipt = null,
                undoEntry = entry,
                message = if (syncTemplate) "已加组并同步到训练模板" else "已仅本次加 $delta 组"
            )
        }
        container.haptics.tick()
    }

    fun setTargetRounds(blockId: String, newRounds: Int, syncTemplate: Boolean = false): kotlinx.coroutines.Job = writeSession {
        val current = _state.value.execution ?: return@writeSession
        val nowWall = clock.wallClockMs()
        val transition = container.sessionRepository.handle(
            current,
            WorkoutFsm.Action.SetTargetRounds(blockId, newRounds, nowWall)
        )
        if (transition.state == current) return@writeSession
        val finished = transition.event is FsmEvent.SessionFinished
        val summary = if (finished) {
            buildSessionSummary(current.sessionId, current.dayTitle, current.startedAt, transition.state.finishedAt ?: nowWall)
        } else null
        val updatedBlock = transition.state.blocks.firstOrNull { it.id == blockId }
        if (syncTemplate && updatedBlock != null) {
            container.planRepository.updateBlockRounds(blockId, updatedBlock.roundsMin, updatedBlock.roundsMax)
        }
        if (finished) clearUndoStack()
        val entry = if (finished) null else SessionUndoEntry.StateSnapshot(current, "调整目标组数为 ${newRounds} 组")
        if (entry != null) pushUndo(entry)
        _state.update {
            it.copy(
                execution = if (finished) null else transition.state,
                undoReceipt = null,
                undoEntry = entry,
                summary = summary ?: it.summary,
                message = if (finished) null else if (syncTemplate) "已修改组数并同步模板" else "已仅本次修改为 ${newRounds} 组"
            )
        }
        container.haptics.tick()
    }

    fun moveSessionBlock(blockId: String, delta: Int, syncTemplate: Boolean = false): kotlinx.coroutines.Job = writeSession {
        val current = _state.value.execution ?: return@writeSession
        val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.MoveBlock(blockId, delta))
        if (transition.state == current) return@writeSession
        if (syncTemplate) {
            container.planRepository.syncSessionLayoutToTemplate(current.dayId, transition.state.blocks)
        }
        val entry = SessionUndoEntry.StateSnapshot(current, "调整动作顺序")
        pushUndo(entry)
        _state.update {
            it.copy(
                execution = transition.state,
                undoReceipt = null,
                undoEntry = entry
            )
        }
        container.haptics.tick()
    }

    fun syncSessionLayoutToTemplate(): kotlinx.coroutines.Job = writeSession {
        val current = _state.value.execution ?: return@writeSession
        container.planRepository.syncSessionLayoutToTemplate(current.dayId, current.blocks)
        container.haptics.confirm()
        _state.update { it.copy(message = "已将本次顺序与目标组数保存到训练模板") }
    }

    fun openSwitchSheet() = _state.update { it.copy(switchSheetOpen = true) }

    fun closeSwitchSheet() = _state.update { it.copy(switchSheetOpen = false) }

    fun jumpToBlock(blockId: String) {
        writeSession {
            val current = _state.value.execution ?: return@writeSession
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.JumpToBlock(blockId))
            val entry = SessionUndoEntry.StateSnapshot(current, "切换动作块")
            pushUndo(entry)
            _state.update {
                it.copy(
                    execution = transition.state,
                    undoReceipt = null,
                    undoEntry = entry,
                    isoTimer = IsometricTimerState(),
                    switchSheetOpen = false
                )
            }
            container.haptics.tick()
        }
    }

    /** 跨日切换：挂起 or 结束，二选一，全程幂等。 */
    fun switchDay(dayId: String, suspendCurrent: Boolean) {
        writeSession {
            if (_state.value.days.none { it.id == dayId && it.totalSlots > 0 }) {
                _state.update { it.copy(message = "请先为训练日添加动作") }
                return@writeSession
            }
            val execution = container.sessionRepository.switchDay(
                current = _state.value.execution,
                newDayId = dayId,
                suspendCurrent = suspendCurrent
            )
            clearUndoStack()
            _state.update {
                it.copy(
                    execution = execution,
                    lastLogged = null,
                    weightRecommendation = null,
                    undoReceipt = null,
                    undoEntry = null,
                    isoTimer = IsometricTimerState(),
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

    private suspend fun buildSessionSummary(
        sessionId: String,
        dayTitle: String,
        startedAt: Long,
        finishedAt: Long
    ): SessionSummaryUi {
        val sets = container.sessionRepository.setsForSession(sessionId)
        val working = sets.filter { !it.isWarmup }
        val warmups = sets.size - working.size
        val volume = working.sumOf { set ->
            val w = (set.actualWeightKg ?: 0.0).coerceAtLeast(0.0)
            val r = set.actualReps ?: 0
            val mult = if (set.lateralitySnapshot == Laterality.UNILATERAL) 2.0 else 1.0
            w * r * mult
        }
        val prs = mutableListOf<SessionPrHit>()
        for ((exerciseId, group) in working.groupBy { it.exerciseId }) {
            val prior = container.telemetryRepository.prSummaryExcludingSession(exerciseId, sessionId)
            if (prior.totalSets <= 0) continue
            val sample = group.first()
            val name = sample.exerciseNameSnapshot
            when (sample.primaryMetricSnapshot) {
                MetricType.WEIGHT_REPS -> {
                    val todayMaxWeight = group.mapNotNull { it.actualWeightKg }.maxOrNull()
                    val todayBestE1Rm = group.mapNotNull { Invariants.epleyOneRepMax(it.actualWeightKg, it.actualReps) }.maxOrNull()
                    when {
                        todayMaxWeight != null && prior.maxWeightKg != null && todayMaxWeight > prior.maxWeightKg + 1e-6 -> {
                            prs += SessionPrHit(name, "新最大负重 ${Invariants.formatWeight(todayMaxWeight)}kg")
                        }
                        todayBestE1Rm != null && prior.bestE1RmKg != null && todayBestE1Rm > prior.bestE1RmKg + 0.1 -> {
                            prs += SessionPrHit(name, "新估算 1RM ${Invariants.formatWeight(todayBestE1Rm)}kg")
                        }
                    }
                }
                MetricType.ISOMETRIC_SEC -> {
                    val todayMax = group.mapNotNull { it.actualDurationSec }.maxOrNull()
                    if (todayMax != null && prior.maxDurationSec != null && todayMax > prior.maxDurationSec) {
                        prs += SessionPrHit(name, "新保持记录 ${todayMax}s")
                    }
                }
                MetricType.DISTANCE_M -> {
                    val todayMaxW = group.mapNotNull { it.actualWeightKg }.maxOrNull()
                    val todayMaxD = group.mapNotNull { it.actualDistanceMeters }.maxOrNull()
                    when {
                        todayMaxW != null && prior.maxWeightKg != null && todayMaxW > prior.maxWeightKg + 1e-6 -> {
                            prs += SessionPrHit(name, "新负重 ${Invariants.formatWeight(todayMaxW)}kg")
                        }
                        todayMaxD != null && prior.maxDistanceMeters != null && todayMaxD > prior.maxDistanceMeters + 1e-6 -> {
                            prs += SessionPrHit(name, "新距离 ${Invariants.formatWeight(todayMaxD)}m")
                        }
                    }
                }
            }
        }
        val durationMin = ((finishedAt - startedAt) / 60_000L).coerceAtLeast(1L)
        val lastTrained = container.telemetryRepository.lastTrainedByDay().associate { it.dayId to it.lastAt }
        val nextSuggestion = NextDayAdvisor.suggest(
            days = _state.value.days,
            lastTrainedByDay = lastTrained,
            nowWallMs = finishedAt
        )?.let { it.dayTitle + " · " + it.reason }
        return SessionSummaryUi(
            dayTitle = dayTitle,
            durationMinutes = durationMin,
            workingSets = working.size,
            warmupSets = warmups,
            totalVolumeKg = volume,
            prs = prs,
            nextSuggestion = nextSuggestion
        )
    }

    /** 今日建议：由 days + 最近训练时间派生（纯函数，不改数据）。 */
    private fun refreshSuggestion() {
        val snapshot = _state.value
        val suggestion = NextDayAdvisor.suggest(
            days = snapshot.days,
            lastTrainedByDay = snapshot.lastTrainedByDay,
            nowWallMs = clock.wallClockMs()
        )
        if (suggestion != snapshot.suggestion) {
            _state.update { it.copy(suggestion = suggestion) }
        }
    }

    /** 打卡操作台的"历史最佳"提示：按动作主记录维度给一句短文案。 */
    private fun formatPrHint(pr: ExercisePrSummary, metric: MetricType): String? {
        if (pr.totalSets <= 0) return null
        return when (metric) {
            MetricType.WEIGHT_REPS -> when {
                pr.bestE1RmKg != null && pr.bestE1RmKg > 0.0 ->
                    "历史最佳 e1RM " + Invariants.formatWeight(pr.bestE1RmKg) + "kg"
                pr.maxWeightKg != null ->
                    "历史最佳 " + Invariants.formatWeight(pr.maxWeightKg) + "kg"
                else -> null
            }
            MetricType.ISOMETRIC_SEC -> pr.maxDurationSec?.let { "历史最佳保持 " + it + "s" }
            MetricType.DISTANCE_M -> pr.maxDistanceMeters?.let {
                "历史最佳距离 " + Invariants.formatWeight(it) + "m"
            }
        }
    }

    private fun formatLastHint(sets: List<LoggedSetEntity>): String? {
        if (sets.isEmpty()) return null
        val joined = sets.take(4).joinToString(" · ") { set ->
            when (set.primaryMetricSnapshot) {
                MetricType.WEIGHT_REPS -> {
                    val w = set.actualWeightKg?.let { Invariants.formatWeight(it) + "kg" } ?: "自重"
                    val r = set.clusterSplitsDone ?: (set.actualReps?.toString() ?: "")
                    "$w×$r"
                }
                MetricType.ISOMETRIC_SEC -> "${set.actualDurationSec ?: 0}s"
                MetricType.DISTANCE_M -> {
                    val w = set.actualWeightKg?.let { Invariants.formatWeight(it) + "kg " } ?: ""
                    val d = set.actualDistanceMeters?.let {
                        if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString()
                    } ?: "0"
                    "$w${d}m"
                }
            }
        }
        val suffix = if (sets.size > 4) " …" else ""
        return "上次 $joined$suffix"
    }

    fun importFrom(uri: Uri, overwriteTemplates: Boolean = true) {
        writeSession {
            if (_state.value.execution != null) {
                _state.update { it.copy(message = "请结束当前训练后再导入备份") }
                return@writeSession
            }
            val report = container.backupService.importFrom(uri, overwriteTemplates)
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

    fun createDay(title: String, subtitle: String, onCreated: (String) -> Unit = {}) {
        viewModelScope.launch {
            val id = container.planRepository.createDay(title, subtitle)
            container.haptics.confirm()
            _state.update { it.copy(message = "已新建训练日：" + title.trim()) }
            onCreated(id)
        }
    }

    fun updateDayMeta(dayId: String, title: String, subtitle: String) {
        viewModelScope.launch {
            container.planRepository.updateDayMeta(dayId, title, subtitle)
            container.haptics.tick()
        }
    }

    fun moveDay(dayId: String, delta: Int) {
        viewModelScope.launch {
            container.planRepository.moveDay(dayId, delta)
            container.haptics.tick()
        }
    }

    fun archiveDay(dayId: String, onArchived: () -> Unit = {}) {
        viewModelScope.launch {
            val ok = container.planRepository.archiveDay(dayId)
            if (ok) {
                container.haptics.soft()
                _state.update { it.copy(message = "已归档训练日（历史记录保留）") }
                onArchived()
            } else {
                _state.update { it.copy(message = "至少保留 1 个训练日") }
            }
        }
    }

    fun addBlock(dayId: String, type: BlockType, roundsMin: Int, roundsMax: Int, restSec: Int) {
        viewModelScope.launch {
            container.planRepository.addBlock(dayId, type, roundsMin, roundsMax, restSec)
            container.haptics.tick()
        }
    }

    fun updateBlockConfig(blockId: String, type: BlockType, roundsMin: Int, roundsMax: Int, restSec: Int) {
        viewModelScope.launch {
            container.planRepository.updateBlockConfig(blockId, type, roundsMin, roundsMax, restSec)
            container.haptics.tick()
        }
    }

    fun moveBlock(dayId: String, blockId: String, delta: Int) {
        viewModelScope.launch {
            container.planRepository.moveBlock(dayId, blockId, delta)
            container.haptics.tick()
        }
    }

    fun deleteBlock(blockId: String) {
        viewModelScope.launch {
            container.planRepository.deleteBlock(blockId)
            container.haptics.soft()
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

    fun deleteSlot(slotId: String) {
        viewModelScope.launch {
            container.planRepository.deleteSlot(slotId)
            container.haptics.soft()
        }
    }

    fun addSlotFromMaster(blockId: String, exerciseId: String, weightKg: Double?) {
        viewModelScope.launch {
            container.planRepository.addSlotFromMaster(blockId, exerciseId, weightKg)
            container.haptics.tick()
        }
    }

    fun addCustomExercise(
        blockId: String,
        name: String,
        metric: MetricType,
        weightKg: Double?,
        laterality: Laterality = Laterality.BILATERAL
    ) {
        viewModelScope.launch {
            container.planRepository.addCustomSlot(blockId, name, metric, weightKg, laterality)
            _state.update { it.copy(message = "已加入模板：" + name) }
        }
    }

    fun updateSlotDetails(
        slotId: String,
        name: String,
        metric: MetricType,
        laterality: Laterality,
        targetWeightKg: Double?,
        repsMin: Int?,
        repsMax: Int?,
        clusterPattern: String?,
        intraRestSec: Int?,
        durationMin: Int?,
        durationMax: Int?,
        distanceMeters: Double?,
        cueText: String?,
        finalCueText: String?
    ) {
        viewModelScope.launch {
            container.planRepository.updateSlotDetails(
                slotId = slotId,
                name = name,
                metric = metric,
                laterality = laterality,
                targetWeightKg = targetWeightKg,
                repsMin = repsMin,
                repsMax = repsMax,
                clusterPattern = clusterPattern,
                intraRestSec = intraRestSec,
                durationMin = durationMin,
                durationMax = durationMax,
                distanceMeters = distanceMeters,
                cueText = cueText,
                finalCueText = finalCueText
            )
            container.haptics.confirm()
            _state.update { it.copy(message = "槽位已更新") }
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    private data class SlotRecommendationKey(
        val sessionId: String,
        val blockId: String,
        val slotId: String,
        val exerciseId: String,
        val totalSetsLogged: Int
    )
}
