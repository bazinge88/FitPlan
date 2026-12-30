package com.suyi.fit.data

import com.suyi.fit.data.backup.Json
import com.suyi.fit.data.backup.asObject
import com.suyi.fit.data.backup.asStringOrNull
import com.suyi.fit.data.backup.array
import com.suyi.fit.data.backup.bool
import com.suyi.fit.data.backup.int
import com.suyi.fit.data.backup.obj
import com.suyi.fit.data.dao.SessionExecutionDao
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.data.entity.WorkoutSessionEntity
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.RestKind
import com.suyi.fit.domain.SessionStatus
import com.suyi.fit.domain.fsm.BlockProgress
import com.suyi.fit.domain.fsm.ExecutionState
import com.suyi.fit.domain.fsm.FsmEvent
import com.suyi.fit.domain.fsm.RestState
import com.suyi.fit.domain.fsm.SetDraft
import com.suyi.fit.domain.fsm.Transition
import com.suyi.fit.domain.fsm.WorkoutFsm
import com.suyi.fit.platform.MonotonicClock
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/** 刚落盘单组的撤销凭据：允许在训练中单步原子回滚。 */
data class LoggedReceipt(
    val setId: String,
    val previousState: ExecutionState,
    val exerciseId: String,
    val updatedWeight: Boolean,
    val previousWeightKg: Double?,
    val summary: String
)

data class HandleResult(
    val transition: Transition,
    val receipt: LoggedReceipt? = null
)

/**
 * 会话执行仓库：把纯状态机接到 Room 上。
 * 每次打卡都是"组明细 + 缺省负重回写 + 游标推进"的单事务提交。
 */
class SessionRepository(
    private val dao: SessionExecutionDao,
    private val planRepository: PlanRepository,
    private val clock: MonotonicClock
) {

    fun observeResumable(): Flow<WorkoutSessionEntity?> = dao.observeResumableSession()

    suspend fun resumable(): WorkoutSessionEntity? = dao.resumableSession()

    suspend fun session(sessionId: String): WorkoutSessionEntity? = dao.session(sessionId)

    suspend fun newSession(dayId: String): ExecutionState? {
        val day = planRepository.day(dayId) ?: return null
        val firstBlockIndex = day.blocks.indexOfFirst { it.slots.isNotEmpty() }.takeIf { it >= 0 } ?: return null
        val now = clock.wallClockMs()
        val state = ExecutionState(
            sessionId = UUID.randomUUID().toString(),
            dayId = day.id,
            dayTitle = day.title,
            startedAt = now,
            status = SessionStatus.ACTIVE,
            blocks = day.blocks,
            blockIndex = firstBlockIndex
        )
        dao.insertSessionIgnore(state.toNewEntity(now))
        return state
    }

    /** 冷启动恢复：游标 + 已落盘组数 + 自由训练快照重建执行态。 */
    suspend fun restore(): ExecutionState? {
        val entity = dao.resumableSession() ?: return null
        val day = planRepository.day(entity.dayIdSnapshot) ?: return null
        val snapshotObj = entity.executionStateJson?.let { Json.parse(it)?.asObject() }

        val orderedBlocks = applySnapshotOrderAndRounds(day.blocks, snapshotObj)
        if (orderedBlocks.isEmpty() || orderedBlocks.all { it.slots.isEmpty() }) return null

        val workingSets = dao.setsForSession(entity.id).filter { !it.isWarmup }
        val countsByBlock = workingSets.groupingBy { it.blockIdSnapshot }.eachCount()
        val completedIds = entity.completedBlockIds
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty()
        val currentIndex = orderedBlocks.indexOfFirst { it.id == entity.activeBlockId && it.slots.isNotEmpty() }
            .takeIf { it >= 0 }
            ?: orderedBlocks.indexOfFirst { it.slots.isNotEmpty() }
            .coerceAtLeast(0)
        val currentBlock = orderedBlocks[currentIndex]
        val safeRound = entity.activeRoundIndex.coerceIn(0, (currentBlock.roundsMax - 1).coerceAtLeast(0))
        val safeSlot = entity.activeSlotIndex.coerceIn(0, (currentBlock.slots.size - 1).coerceAtLeast(0))

        val savedProgressObj = snapshotObj?.obj("progress")
        val progress = orderedBlocks.mapIndexed { index, block ->
            val logged = countsByBlock[block.id] ?: 0
            val savedBlock = savedProgressObj?.obj(block.id)
            if (savedBlock != null) {
                val r = if (index == currentIndex) safeRound else (savedBlock.int("roundIndex") ?: 0).coerceIn(0, (block.roundsMax - 1).coerceAtLeast(0))
                val s = if (index == currentIndex) safeSlot else (savedBlock.int("slotIndex") ?: 0).coerceIn(0, (block.slots.size - 1).coerceAtLeast(0))
                val pend = if (index == currentIndex) entity.pendingOptionalRound else (savedBlock.bool("pendingOptionalRound") ?: false)
                block.id to BlockProgress(
                    roundIndex = r,
                    slotIndex = s,
                    setsLogged = logged,
                    setsSkipped = savedBlock.int("setsSkipped") ?: 0,
                    pendingOptionalRound = pend,
                    done = savedBlock.bool("done") ?: (block.id in completedIds),
                    skipped = savedBlock.bool("skipped") ?: false
                )
            } else {
                val slotCount = block.slots.size.coerceAtLeast(1)
                val inferredDone = block.slots.isNotEmpty() && logged >= slotCount * block.roundsMax
                val isDone = block.id in completedIds || inferredDone
                val roundIdx = if (index == currentIndex) {
                    safeRound
                } else {
                    (logged / slotCount).coerceIn(0, (block.roundsMax - 1).coerceAtLeast(0))
                }
                val slotIdx = if (index == currentIndex) {
                    safeSlot
                } else {
                    (logged % slotCount).coerceIn(0, (block.slots.size - 1).coerceAtLeast(0))
                }
                val pendingOpt = if (index == currentIndex) {
                    entity.pendingOptionalRound
                } else {
                    !isDone && block.roundsMax > block.roundsMin &&
                        logged > 0 && logged % slotCount == 0 && (logged / slotCount) >= block.roundsMin
                }
                block.id to BlockProgress(
                    roundIndex = roundIdx,
                    slotIndex = slotIdx,
                    setsLogged = logged,
                    pendingOptionalRound = pendingOpt,
                    done = isDone
                )
            }
        }.toMap()

        val rest = entity.restTargetElapsedMs?.let { target ->
            RestState(
                kind = entity.restKind ?: RestKind.ROUND_REST,
                durationSec = entity.restDurationSec ?: 90,
                targetElapsedMs = target,
                wallDeadlineMs = entity.restWallDeadlineMs ?: 0L
            )
        }

        return ExecutionState(
            sessionId = entity.id,
            dayId = entity.dayIdSnapshot,
            dayTitle = entity.dayTitleSnapshot,
            startedAt = entity.startedAt,
            status = if (entity.status == SessionStatus.PAUSED) SessionStatus.PAUSED else SessionStatus.ACTIVE,
            blocks = orderedBlocks,
            blockIndex = currentIndex,
            roundIndex = safeRound,
            slotIndex = safeSlot,
            clusterStage = entity.clusterStage,
            clusterReps = entity.clusterSplitsJson
                ?.split(',')
                ?.mapNotNull { it.trim().toIntOrNull() }
                ?: emptyList(),
            progress = progress,
            pendingOptionalRound = entity.pendingOptionalRound,
            awaitingSkippedDecision = snapshotObj?.bool("awaitingSkippedDecision") ?: false,
            rest = rest
        )
    }

    /** 应用一个动作：状态机算出新状态，然后按需原子落盘。 */
    suspend fun handle(state: ExecutionState, action: WorkoutFsm.Action): Transition =
        handleWithReceipt(state, action).transition

    /** 与 handle 相同，但当本次动作写入了 logged_sets 时返回可供单步撤销的凭据。 */
    suspend fun handleWithReceipt(state: ExecutionState, action: WorkoutFsm.Action): HandleResult {
        val transition = WorkoutFsm.apply(state, action)
        if (transition.state == state && transition.draft == null) return HandleResult(transition)

        val now = clock.wallClockMs()
        val cursor = cursorEntity(transition.state, now) ?: return HandleResult(transition)
        val draft = transition.draft
        var receipt: LoggedReceipt? = null
        if (draft != null) {
            val prevWeight = planRepository.latestWeight(draft.exerciseId)
            val entity = draft.toEntity(state.sessionId, now)
            val rememberWeight = if (draft.isWarmup) null else draft.weightKg
            val inserted = dao.logSetAtomically(
                set = entity,
                weightToRemember = rememberWeight,
                cursorSession = cursor
            )
            if (inserted) {
                receipt = LoggedReceipt(
                    setId = entity.id,
                    previousState = state,
                    exerciseId = draft.exerciseId,
                    updatedWeight = rememberWeight != null,
                    previousWeightKg = prevWeight,
                    summary = formatDraftSummary(draft)
                )
            }
        } else {
            dao.saveCursor(cursor)
        }

        if (transition.state.status == SessionStatus.COMPLETED || transition.state.status == SessionStatus.ABORTED) {
            val finished = transition.state.finishedAt ?: now
            dao.closeSession(transition.state.sessionId, transition.state.status, finished)
        }
        return HandleResult(transition, receipt)
    }

    /** 单步原子撤销上一组：删除组记录、恢复上次重量、回滚游标。 */
    suspend fun undoLastSet(receipt: LoggedReceipt): ExecutionState {
        val now = clock.wallClockMs()
        val cursor = cursorEntity(receipt.previousState, now)
        if (cursor != null) {
            dao.undoSetAtomically(
                setId = receipt.setId,
                exerciseId = receipt.exerciseId,
                restoreWeight = receipt.updatedWeight,
                previousWeightKg = receipt.previousWeightKg,
                cursorSession = cursor
            )
        }
        return receipt.previousState
    }

    /** 撤销非写库操作（跳过组/跳过块/提前结束块/改组数/调顺序）：直接回滚会话游标与快照。 */
    suspend fun restoreSnapshot(previousState: ExecutionState): ExecutionState {
        val now = clock.wallClockMs()
        val cursor = cursorEntity(previousState, now)
        if (cursor != null) {
            dao.saveCursor(cursor)
        }
        return previousState
    }

    private fun formatDraftSummary(draft: SetDraft): String {
        val prefix = if (draft.isWarmup) "热身 " else ""
        val weight = draft.weightKg?.let { Invariants.formatWeight(it) + "kg" }
        val detail = when (draft.metric) {
            MetricType.WEIGHT_REPS -> {
                val w = weight ?: "自重"
                val r = draft.clusterSplitsDone ?: (draft.reps?.toString() ?: "")
                "$w×$r"
            }
            MetricType.ISOMETRIC_SEC -> {
                val w = if (weight != null) "$weight " else ""
                "$w${draft.durationSec ?: 0}s"
            }
            MetricType.DISTANCE_M -> {
                val w = if (weight != null) "$weight " else ""
                val d = draft.distanceMeters?.let {
                    if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString()
                } ?: "0"
                "$w${d}m"
            }
        }
        return prefix + draft.exerciseName + " " + detail
    }

    suspend fun setsForSession(sessionId: String): List<LoggedSetEntity> = dao.setsForSession(sessionId)

    suspend fun updateSet(set: LoggedSetEntity) = dao.editHistorySet(set)

    suspend fun deleteSet(setId: String) = dao.deleteHistorySet(setId)

    suspend fun deleteSession(sessionId: String) = dao.deleteHistorySession(sessionId)

    suspend fun setExcluded(sessionId: String, excluded: Boolean) = dao.changeInclusion(sessionId, excluded)

    /**
     * 非线性跨日切换：
     * - suspendCurrent = true：挂起当前会话（保留游标，可随时切回）
     * - false：结束当前会话并开新的训练日
     * 全过程幂等：切到当前日直接返回原状态，不产生幽灵会话。
     */
    suspend fun switchDay(current: ExecutionState?, newDayId: String, suspendCurrent: Boolean): ExecutionState? {
        if (current != null && current.dayId == newDayId) return current
        if (current != null) {
            val now = clock.wallClockMs()
            handle(current, when {
                suspendCurrent -> WorkoutFsm.Action.Pause(now)
                current.totalSetsLogged > 0 -> WorkoutFsm.Action.FinishEarly(now)
                else -> WorkoutFsm.Action.Abort(now)
            })
        }
        // 切回一个已挂起的训练日：复用原会话，进度不丢、不产生重复会话
        val resumable = dao.pausedSessionForDay(newDayId)
        if (resumable != null) {
            dao.updateSession(resumable.copy(status = SessionStatus.ACTIVE, lastActiveAt = clock.wallClockMs()))
            return restore()
        }
        return newSession(newDayId)
    }

    private fun applySnapshotOrderAndRounds(
        templateBlocks: List<PlanBlock>,
        snapshot: com.suyi.fit.data.backup.JsonValue.Obj?
    ): List<PlanBlock> {
        if (snapshot == null) return templateBlocks
        val overrides = snapshot.obj("roundOverrides")
        val updatedById = templateBlocks.associate { block ->
            val ov = overrides?.obj(block.id)
            val min = ov?.int("min")?.coerceIn(1, Invariants.MAX_ROUNDS) ?: block.roundsMin
            val max = ov?.int("max")?.coerceIn(min, Invariants.MAX_ROUNDS) ?: block.roundsMax
            block.id to block.copy(roundsMin = min, roundsMax = max)
        }
        val order = snapshot.array("blockOrder").mapNotNull { it.asStringOrNull() }
        if (order.isEmpty()) return templateBlocks.map { updatedById[it.id] ?: it }
        val result = mutableListOf<PlanBlock>()
        val seen = mutableSetOf<String>()
        for (id in order) {
            val b = updatedById[id] ?: continue
            if (seen.add(id)) result.add(b)
        }
        for (b in templateBlocks) {
            if (seen.add(b.id)) result.add(updatedById[b.id] ?: b)
        }
        return result
    }

    private fun serializeExecutionSnapshot(state: ExecutionState): String {
        val roundOverrides = state.blocks.associate { b ->
            b.id to Json.obj(
                "min" to Json.int(b.roundsMin),
                "max" to Json.int(b.roundsMax)
            )
        }
        val progressMap = state.progress.mapValues { (_, p) ->
            Json.obj(
                "roundIndex" to Json.int(p.roundIndex),
                "slotIndex" to Json.int(p.slotIndex),
                "setsSkipped" to Json.int(p.setsSkipped),
                "pendingOptionalRound" to Json.bool(p.pendingOptionalRound),
                "done" to Json.bool(p.done),
                "skipped" to Json.bool(p.skipped)
            )
        }
        val root = Json.obj(
            "blockOrder" to Json.arr(state.blocks.map { Json.str(it.id) }),
            "roundOverrides" to com.suyi.fit.data.backup.JsonValue.Obj(roundOverrides),
            "progress" to com.suyi.fit.data.backup.JsonValue.Obj(progressMap),
            "awaitingSkippedDecision" to Json.bool(state.awaitingSkippedDecision)
        )
        return Json.write(root)
    }

    private suspend fun cursorEntity(state: ExecutionState, lastActiveAt: Long): WorkoutSessionEntity? {
        val existing = dao.session(state.sessionId) ?: return null
        val completedIds = state.progress.entries
            .filter { it.value.done }
            .map { it.key }
            .takeIf { it.isNotEmpty() }
            ?.joinToString(",")
        return existing.copy(
            status = state.status,
            excludedFromStats = state.status == SessionStatus.ABORTED,
            lastActiveAt = lastActiveAt,
            finishedAt = state.finishedAt ?: existing.finishedAt,
            activeBlockId = state.currentBlock?.id,
            activeRoundIndex = state.roundIndex,
            activeSlotIndex = state.slotIndex,
            clusterStage = state.clusterStage,
            clusterSplitsJson = state.clusterReps.takeIf { it.isNotEmpty() }?.joinToString(","),
            restKind = state.rest?.kind,
            restDurationSec = state.rest?.durationSec,
            restTargetElapsedMs = state.rest?.targetElapsedMs,
            restWallDeadlineMs = state.rest?.wallDeadlineMs,
            pendingOptionalRound = state.pendingOptionalRound,
            completedBlockIds = completedIds,
            executionStateJson = serializeExecutionSnapshot(state)
        )
    }

    private fun ExecutionState.toNewEntity(now: Long) = WorkoutSessionEntity(
        id = sessionId,
        dayIdSnapshot = dayId,
        dayTitleSnapshot = dayTitle,
        status = status,
        startedAt = startedAt,
        lastActiveAt = now,
        finishedAt = null,
        activeBlockId = currentBlock?.id,
        activeRoundIndex = roundIndex,
        activeSlotIndex = slotIndex
    )

    private fun SetDraft.toEntity(sessionId: String, now: Long) = LoggedSetEntity(
        id = UUID.randomUUID().toString(),
        sessionId = sessionId,
        exerciseId = exerciseId,
        exerciseNameSnapshot = exerciseName,
        blockIdSnapshot = blockId,
        blockLabelSnapshot = blockLabel,
        blockTypeSnapshot = blockType,
        primaryMetricSnapshot = metric,
        lateralitySnapshot = laterality,
        roundIndex = roundIndex,
        isClusterSet = isClusterSet,
        clusterSplitsDone = clusterSplitsDone,
        actualWeightKg = weightKg,
        actualReps = reps,
        actualDurationSec = durationSec,
        actualDistanceMeters = distanceMeters,
        isWarmup = isWarmup,
        completedAt = now,
        rpe = rpe
    )

    companion object {
        fun eventOf(transition: Transition): FsmEvent? = transition.event
    }
}
