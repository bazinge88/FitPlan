package com.suyi.fit.ui.workout

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.suyi.fit.data.LoggedReceipt
import com.suyi.fit.data.backup.ImportReport
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.di.AppContainer
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.ExercisePrSummary
import com.suyi.fit.domain.ExerciseTelemetryPoint
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.SessionStatus
import com.suyi.fit.domain.WeightRecommendation
import com.suyi.fit.domain.WeightRecommender
import com.suyi.fit.domain.fsm.ExecutionState
import com.suyi.fit.domain.fsm.FsmEvent
import com.suyi.fit.domain.fsm.SetDraft
import com.suyi.fit.domain.fsm.WorkoutFsm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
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

data class SessionSummaryUi(
    val dayTitle: String,
    val durationMinutes: Long,
    val workingSets: Int,
    val warmupSets: Int,
    val totalVolumeKg: Double,
    val prs: List<SessionPrHit>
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
    val lastHint: String? = null,
    val weightRecommendation: WeightRecommendation? = null,
    val isoTimer: IsometricTimerState = IsometricTimerState(),
    val keepScreenOn: Boolean = false,
    val summary: SessionSummaryUi? = null,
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
                        _state.update { it.copy(lastHint = null, weightRecommendation = null) }
                    } else {
                        val exec = _state.value.execution ?: return@collectLatest
                        val slot = exec.currentSlot ?: return@collectLatest
                        val block = exec.currentBlock ?: return@collectLatest
                        val recentDesc = container.telemetryRepository.recentWorkingSets(key.exerciseId, limit = 40)
                        val (currentSets, historySessions) = WeightRecommender.partitionBySession(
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
                        _state.update { it.copy(lastHint = hint, weightRecommendation = rec) }
                    }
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

    fun pauseSession() {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val transition = container.sessionRepository.handle(current, WorkoutFsm.Action.Pause(clock.wallClockMs()))
            _state.update { it.copy(execution = transition.state, undoReceipt = null, message = "已挂起，可随时恢复") }
        }
    }

    fun abortSession() {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            container.sessionRepository.handle(current, WorkoutFsm.Action.Abort(clock.wallClockMs()))
            _state.update {
                it.copy(
                    execution = null,
                    undoReceipt = null,
                    isoTimer = IsometricTimerState(),
                    message = "已放弃本次训练"
                )
            }
        }
    }

    /** 提前收工：已打卡至少 1 组时按 COMPLETED 归档并生成完赛战报。 */
    fun finishSessionManually() {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val now = clock.wallClockMs()
            container.sessionRepository.handle(current, WorkoutFsm.Action.FinishEarly(now))
            container.haptics.confirm()
            val summary = buildSessionSummary(current.sessionId, current.dayTitle, current.startedAt, now)
            _state.update {
                it.copy(
                    execution = null,
                    undoReceipt = null,
                    isoTimer = IsometricTimerState(),
                    summary = summary
                )
            }
        }
    }

    fun completeSet(
        weightKg: Double?,
        reps: Int?,
        durationSec: Int?,
        distanceMeters: Double?,
        isWarmup: Boolean = false
    ) {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val nowWall = clock.wallClockMs()
            val action = WorkoutFsm.Action.CompleteSet(
                weightKg = weightKg,
                reps = reps,
                durationSec = durationSec,
                distanceMeters = distanceMeters,
                elapsedNow = clock.elapsedRealtimeMs(),
                wallNow = nowWall,
                isWarmup = isWarmup
            )
            val result = container.sessionRepository.handleWithReceipt(current, action)
            val transition = result.transition
            if (transition.state == current && transition.draft == null) return@launch
            container.haptics.confirm()
            val finished = transition.event is FsmEvent.SessionFinished
            val summary = if (finished) {
                buildSessionSummary(current.sessionId, current.dayTitle, current.startedAt, transition.state.finishedAt ?: nowWall)
            } else null
            _state.update {
                it.copy(
                    execution = if (finished) null else transition.state,
                    lastLogged = transition.draft,
                    undoReceipt = if (finished) null else result.receipt,
                    isoTimer = IsometricTimerState(),
                    summary = summary ?: it.summary,
                    message = if (isWarmup) "已记录热身组（不计入容量与 PR）" else null
                )
            }
        }
    }

    fun undoLastSet() {
        viewModelScope.launch {
            val receipt = _state.value.undoReceipt ?: return@launch
            val restored = container.sessionRepository.undoLastSet(receipt)
            container.haptics.soft()
            _state.update {
                it.copy(
                    execution = restored,
                    undoReceipt = null,
                    isoTimer = IsometricTimerState(),
                    message = "已撤销：" + receipt.summary
                )
            }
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
            _state.update { it.copy(execution = transition.state, undoReceipt = null) }
            container.haptics.tick()
        }
    }

    fun finishBlockNow() {
        viewModelScope.launch {
            val current = _state.value.execution ?: return@launch
            val nowWall = clock.wallClockMs()
            val transition = container.sessionRepository.handle(
                current,
                WorkoutFsm.Action.FinishBlockNow(clock.elapsedRealtimeMs(), nowWall)
            )
            val finished = transition.event is FsmEvent.SessionFinished
            val summary = if (finished) {
                buildSessionSummary(current.sessionId, current.dayTitle, current.startedAt, transition.state.finishedAt ?: nowWall)
            } else null
            _state.update {
                it.copy(
                    execution = if (finished) null else transition.state,
                    undoReceipt = null,
                    isoTimer = IsometricTimerState(),
                    summary = summary ?: it.summary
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
            _state.update {
                it.copy(
                    execution = transition.state,
                    undoReceipt = null,
                    isoTimer = IsometricTimerState(),
                    switchSheetOpen = false
                )
            }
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
                    undoReceipt = null,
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
            val w = set.actualWeightKg ?: 0.0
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
        return SessionSummaryUi(
            dayTitle = dayTitle,
            durationMinutes = durationMin,
            workingSets = working.size,
            warmupSets = warmups,
            totalVolumeKg = volume,
            prs = prs
        )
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
        viewModelScope.launch {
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
