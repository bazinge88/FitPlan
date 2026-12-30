package com.suyi.fit.domain.fsm

import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.PlanSlot
import com.suyi.fit.domain.RestKind
import com.suyi.fit.domain.SessionStatus

/** 休息计时：目标单调时间戳 + 墙钟兜底，永不靠 delay 累加。 */
data class RestState(
    val kind: RestKind,
    val durationSec: Int,
    val targetElapsedMs: Long,
    val wallDeadlineMs: Long
) {
    fun remainingMs(elapsedNow: Long, wallNow: Long): Long {
        val monotonic = targetElapsedMs - elapsedNow
        val byWall = wallDeadlineMs - wallNow
        // 设备重启后 elapsedRealtime 归零，remaining 会超过整段时长 —— 此时只能信墙钟。
        val plausible = monotonic <= durationSec * 1_000L
        val chosen = if (plausible) monotonic else byWall
        return chosen.coerceAtLeast(0L)
    }

    fun extend(deltaSec: Int, elapsedNow: Long, wallNow: Long): RestState {
        val newDurationSec = (durationSec + deltaSec).coerceIn(5, 900)
        val remaining = remainingMs(elapsedNow, wallNow)
        val newRemaining = (remaining + deltaSec * 1_000L).coerceIn(0L, newDurationSec * 1_000L)
        return copy(
            durationSec = newDurationSec,
            targetElapsedMs = elapsedNow + newRemaining,
            wallDeadlineMs = wallNow + newRemaining
        )
    }
}

data class BlockProgress(
    val roundIndex: Int = 0,
    val slotIndex: Int = 0,
    val setsLogged: Int = 0,
    val setsSkipped: Int = 0,
    val pendingOptionalRound: Boolean = false,
    val done: Boolean = false,
    val skipped: Boolean = false
)

/** 会话执行态：完全不可变，任何迁移都产出新实例。 */
data class ExecutionState(
    val sessionId: String,
    val dayId: String,
    val dayTitle: String,
    val startedAt: Long,
    val status: SessionStatus,
    val blocks: List<PlanBlock>,
    val blockIndex: Int = 0,
    val roundIndex: Int = 0,
    val slotIndex: Int = 0,
    val clusterStage: Int = 0,
    val clusterReps: List<Int> = emptyList(),
    val progress: Map<String, BlockProgress> = emptyMap(),
    val pendingOptionalRound: Boolean = false,
    val awaitingSkippedDecision: Boolean = false,
    val rest: RestState? = null,
    val finishedAt: Long? = null
) {
    val currentBlock: PlanBlock? get() = blocks.getOrNull(blockIndex)
    val currentSlot: PlanSlot? get() = currentBlock?.slots?.getOrNull(slotIndex)

    val isLastSlotOfRound: Boolean
        get() {
            val block = currentBlock ?: return false
            return slotIndex == block.slots.size - 1
        }

    val isBlockFinalRound: Boolean
        get() {
            val block = currentBlock ?: return false
            return roundIndex + 1 >= block.roundsMin
        }

    val isFinalSetOfBlock: Boolean
        get() = isLastSlotOfRound && isBlockFinalRound

    val totalSetsLogged: Int get() = progress.values.sumOf { it.setsLogged }

    val totalSetsSkipped: Int get() = progress.values.sumOf { it.setsSkipped }

    val skippedBlockCount: Int get() = progress.values.count { it.skipped }

    val setsPlanned: Int
        get() = blocks.sumOf { block -> block.slots.size * block.roundsMin }
}

/** 一次打卡产生的不可变快照草稿。 */
data class SetDraft(
    val exerciseId: String,
    val exerciseName: String,
    val blockId: String,
    val blockLabel: String,
    val blockType: BlockType,
    val metric: MetricType,
    val laterality: Laterality,
    val roundIndex: Int,
    val isClusterSet: Boolean,
    val clusterSplitsDone: String?,
    val weightKg: Double?,
    val reps: Int?,
    val durationSec: Int?,
    val distanceMeters: Double?,
    val isWarmup: Boolean = false,
    /** v3：可选主观用力程度（6/8/10）。 */
    val rpe: Int? = null
)

sealed interface FsmEvent {
    data object RestStarted : FsmEvent
    data object SessionFinished : FsmEvent
    data class BlockFinished(val blockId: String) : FsmEvent
    data class BlockSkipped(val blockId: String) : FsmEvent
    data object SetSkipped : FsmEvent
    data object AwaitingSkippedDecision : FsmEvent
    data object SessionPaused : FsmEvent
    data object RestSkipped : FsmEvent
}

data class Transition(
    val state: ExecutionState,
    val draft: SetDraft? = null,
    val event: FsmEvent? = null
)
