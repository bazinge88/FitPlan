package com.suyi.fit.domain.fsm

import com.suyi.fit.domain.RestKind
import com.suyi.fit.domain.SessionStatus

/**
 * 确定性状态机：给定 (state, action) 必然得到唯一新状态。
 * 不碰数据库、不碰 Android API，纯 Kotlin，可直接单测。
 *
 * 流转规则：
 * - 独立组：完成 1 组 → 组间休息 → 下一组。
 * - 超级组 / 三连组：A1 → A2(→A3) 轮转，仅轮末触发轮间休息。
 * - 群聚组：按 "4+4" 拆微阶段，阶段间 15s 微间歇，末段一次性落盘整组。
 * - 3-4 轮弹性：达到 roundsMin 后停在 pendingOptionalRound，等用户加轮或进块。
 */
object WorkoutFsm {

    sealed interface Action {
        data class CompleteSet(
            val weightKg: Double?,
            val reps: Int?,
            val durationSec: Int?,
            val distanceMeters: Double?,
            val elapsedNow: Long,
            val wallNow: Long,
            val isWarmup: Boolean = false
        ) : Action

        data class AdjustRest(val deltaSec: Int, val elapsedNow: Long, val wallNow: Long) : Action
        data object SkipRest : Action
        data object AddExtraRound : Action
        data class FinishBlockNow(val elapsedNow: Long, val wallNow: Long) : Action
        data class JumpToBlock(val blockId: String) : Action
        data class Pause(val wallNow: Long) : Action
        data class Resume(val wallNow: Long) : Action
        data class FinishEarly(val wallNow: Long) : Action
        data class Abort(val wallNow: Long) : Action
    }

    fun apply(state: ExecutionState, action: Action): Transition = when (action) {
        is Action.CompleteSet -> completeSet(state, action)
        is Action.AdjustRest -> adjustRest(state, action)
        Action.SkipRest -> Transition(state.copy(rest = null), event = FsmEvent.RestSkipped)
        Action.AddExtraRound -> addExtraRound(state)
        is Action.FinishBlockNow -> finishBlockNow(state, action)
        is Action.JumpToBlock -> jumpToBlock(state, action.blockId)
        is Action.Pause -> if (state.status == SessionStatus.ACTIVE) {
            Transition(state.copy(status = SessionStatus.PAUSED), event = FsmEvent.SessionPaused)
        } else {
            Transition(state)
        }
        is Action.Resume -> if (state.status == SessionStatus.PAUSED) {
            Transition(state.copy(status = SessionStatus.ACTIVE))
        } else {
            Transition(state)
        }
        is Action.FinishEarly -> if (state.status.isOpen) {
            Transition(
                state.copy(
                    status = SessionStatus.COMPLETED,
                    pendingOptionalRound = false,
                    finishedAt = action.wallNow,
                    rest = null
                ),
                event = FsmEvent.SessionFinished
            )
        } else {
            Transition(state)
        }
        is Action.Abort -> if (state.status.isOpen) {
            Transition(state.copy(status = SessionStatus.ABORTED, finishedAt = action.wallNow, rest = null))
        } else {
            Transition(state)
        }
    }

    private val SessionStatus.isOpen: Boolean
        get() = this == SessionStatus.ACTIVE || this == SessionStatus.PAUSED

    /** 组合标签：取首槽位编码的字母前缀（A1 -> A组，4A -> 4组，1 -> 1组）。 */
    internal fun blockLabelOf(block: com.suyi.fit.domain.PlanBlock): String {
        val prefix = block.slots.firstOrNull()?.code?.take(1)?.uppercase() ?: "?"
        return prefix + "组"
    }

    private fun completeSet(state: ExecutionState, action: Action.CompleteSet): Transition {
        if (state.status != SessionStatus.ACTIVE) return Transition(state)
        val block = state.currentBlock ?: return Transition(state)
        val slot = state.currentSlot ?: return Transition(state)

        // 热身组：仅记录，不推进正式轮次、不进群聚微阶段、不触发强制休息
        if (action.isWarmup) {
            val draft = SetDraft(
                exerciseId = slot.exerciseId,
                exerciseName = slot.name,
                blockId = block.id,
                blockLabel = blockLabelOf(block),
                blockType = block.type,
                metric = slot.metric,
                laterality = slot.laterality,
                roundIndex = state.roundIndex + 1,
                isClusterSet = false,
                clusterSplitsDone = null,
                weightKg = action.weightKg,
                reps = action.reps,
                durationSec = action.durationSec,
                distanceMeters = action.distanceMeters,
                isWarmup = true
            )
            return Transition(state, draft)
        }

        // 若处于弹性加轮选择态且用户直接打卡，自动视为确认加轮
        val activeState = if (state.pendingOptionalRound) {
            val updated = state.progress.toMutableMap()
            updated[block.id] = (updated[block.id] ?: BlockProgress()).copy(pendingOptionalRound = false)
            state.copy(pendingOptionalRound = false, progress = updated)
        } else {
            state
        }

        val splits = slot.clusterSplits

        // 群聚：还没到最后一段 → 只推进微阶段并发起微间歇
        if (splits.size >= 2 && activeState.clusterStage < splits.size - 1) {
            val stageReps = action.reps ?: splits[activeState.clusterStage]
            val intraSec = slot.intraRestSec ?: 15
            return Transition(
                activeState.copy(
                    clusterStage = activeState.clusterStage + 1,
                    clusterReps = activeState.clusterReps + stageReps,
                    rest = RestState(
                        kind = RestKind.INTRA_SET,
                        durationSec = intraSec,
                        targetElapsedMs = action.elapsedNow + intraSec * 1_000L,
                        wallDeadlineMs = action.wallNow + intraSec * 1_000L
                    )
                ),
                event = FsmEvent.RestStarted
            )
        }

        val actualSplits = if (splits.size >= 2) {
            activeState.clusterReps + (action.reps ?: splits.last())
        } else {
            emptyList()
        }
        val finalReps = when {
            splits.size >= 2 -> actualSplits.sum()
            else -> action.reps
        }

        val draft = SetDraft(
            exerciseId = slot.exerciseId,
            exerciseName = slot.name,
            blockId = block.id,
            blockLabel = blockLabelOf(block),
            blockType = block.type,
            metric = slot.metric,
            laterality = slot.laterality,
            roundIndex = activeState.roundIndex + 1,
            isClusterSet = splits.size >= 2,
            clusterSplitsDone = if (splits.size >= 2) actualSplits.joinToString("+") else null,
            weightKg = action.weightKg,
            reps = finalReps,
            durationSec = action.durationSec,
            distanceMeters = action.distanceMeters,
            isWarmup = false
        )

        return advance(activeState.copy(clusterStage = 0, clusterReps = emptyList()), block.id, action, draft)
    }

    private fun advance(
        state: ExecutionState,
        blockId: String,
        action: Action.CompleteSet,
        draft: SetDraft
    ): Transition {
        val block = state.currentBlock ?: return Transition(state, draft)
        val progress = state.progress.toMutableMap()
        val existing = progress[blockId] ?: BlockProgress()

        // 组内还有下一个动作（超级组 / 三连组轮转）
        if (state.slotIndex < block.slots.size - 1) {
            val nextSlot = state.slotIndex + 1
            progress[blockId] = existing.copy(
                roundIndex = state.roundIndex,
                slotIndex = nextSlot,
                setsLogged = existing.setsLogged + 1,
                pendingOptionalRound = false
            )
            return Transition(
                state.copy(slotIndex = nextSlot, progress = progress, rest = null),
                draft
            )
        }

        val nextRound = state.roundIndex + 1
        val roundRest = RestState(
            kind = RestKind.ROUND_REST,
            durationSec = block.restAfterRoundSec,
            targetElapsedMs = action.elapsedNow + block.restAfterRoundSec * 1_000L,
            wallDeadlineMs = action.wallNow + block.restAfterRoundSec * 1_000L
        )

        return when {
            nextRound < block.roundsMin -> {
                progress[blockId] = existing.copy(
                    roundIndex = nextRound,
                    slotIndex = 0,
                    setsLogged = existing.setsLogged + 1,
                    pendingOptionalRound = false
                )
                Transition(
                    state.copy(
                        roundIndex = nextRound,
                        slotIndex = 0,
                        progress = progress,
                        rest = roundRest
                    ),
                    draft,
                    FsmEvent.RestStarted
                )
            }

            nextRound < block.roundsMax -> {
                progress[blockId] = existing.copy(
                    roundIndex = nextRound,
                    slotIndex = 0,
                    setsLogged = existing.setsLogged + 1,
                    pendingOptionalRound = true
                )
                // 弹性轮次到达 roundsMin 后立即开始轮间休息，供训练者休息同时决定是否加轮
                Transition(
                    state.copy(
                        roundIndex = nextRound,
                        slotIndex = 0,
                        progress = progress,
                        pendingOptionalRound = true,
                        rest = roundRest
                    ),
                    draft,
                    FsmEvent.RestStarted
                )
            }

            else -> {
                progress[blockId] = existing.copy(
                    roundIndex = state.roundIndex,
                    slotIndex = 0,
                    setsLogged = existing.setsLogged + 1,
                    pendingOptionalRound = false
                )
                finishCurrentBlock(state.copy(progress = progress), action, draft)
            }
        }
    }

    private fun nextUnfinishedBlockIndex(
        blocks: List<com.suyi.fit.domain.PlanBlock>,
        progress: Map<String, BlockProgress>,
        currentIndex: Int
    ): Int? {
        if (blocks.isEmpty()) return null
        val order = ((currentIndex + 1) until blocks.size) + (0 until currentIndex)
        return order.firstOrNull { idx ->
            val candidate = blocks[idx]
            candidate.slots.isNotEmpty() && progress[candidate.id]?.done != true
        }
    }

    private fun finishCurrentBlock(
        state: ExecutionState,
        action: Action.CompleteSet,
        draft: SetDraft?
    ): Transition {
        val block = state.currentBlock ?: return Transition(state, draft)
        val progress = state.progress.toMutableMap()
        progress[block.id] = (progress[block.id] ?: BlockProgress()).copy(
            done = true,
            slotIndex = 0,
            pendingOptionalRound = false
        )
        val nextIndex = nextUnfinishedBlockIndex(state.blocks, progress, state.blockIndex)

        if (nextIndex == null) {
            return Transition(
                state.copy(
                    progress = progress,
                    status = SessionStatus.COMPLETED,
                    pendingOptionalRound = false,
                    finishedAt = action.wallNow,
                    rest = null
                ),
                draft,
                FsmEvent.SessionFinished
            )
        }

        val nextBlock = state.blocks[nextIndex]
        val saved = progress[nextBlock.id]
        val nextRound = (saved?.roundIndex ?: 0).coerceIn(0, (nextBlock.roundsMax - 1).coerceAtLeast(0))
        val nextSlot = (saved?.slotIndex ?: 0).coerceIn(0, (nextBlock.slots.size - 1).coerceAtLeast(0))
        val rest = RestState(
            kind = RestKind.ROUND_REST,
            durationSec = block.restAfterRoundSec,
            targetElapsedMs = action.elapsedNow + block.restAfterRoundSec * 1_000L,
            wallDeadlineMs = action.wallNow + block.restAfterRoundSec * 1_000L
        )
        return Transition(
            state.copy(
                blockIndex = nextIndex,
                roundIndex = nextRound,
                slotIndex = nextSlot,
                clusterStage = 0,
                clusterReps = emptyList(),
                progress = progress,
                pendingOptionalRound = saved?.pendingOptionalRound ?: false,
                rest = rest
            ),
            draft,
            FsmEvent.BlockFinished(block.id)
        )
    }

    private fun adjustRest(state: ExecutionState, action: Action.AdjustRest): Transition {
        val rest = state.rest ?: return Transition(state)
        val extended = rest.extend(action.deltaSec, action.elapsedNow, action.wallNow)
        val remaining = extended.remainingMs(action.elapsedNow, action.wallNow)
        return Transition(state.copy(rest = if (remaining <= 0L) null else extended))
    }

    private fun addExtraRound(state: ExecutionState): Transition {
        if (!state.pendingOptionalRound) return Transition(state)
        val block = state.currentBlock ?: return Transition(state)
        if (state.roundIndex >= block.roundsMax) return Transition(state)
        val progress = state.progress.toMutableMap()
        progress[block.id] = (progress[block.id] ?: BlockProgress()).copy(
            roundIndex = state.roundIndex,
            slotIndex = 0,
            pendingOptionalRound = false
        )
        return Transition(
            state.copy(
                pendingOptionalRound = false,
                slotIndex = 0,
                roundIndex = state.roundIndex,
                progress = progress
            )
        )
    }

    private fun finishBlockNow(state: ExecutionState, action: Action.FinishBlockNow): Transition {
        val block = state.currentBlock ?: return Transition(state)
        if (!state.pendingOptionalRound) return Transition(state)
        val progress = state.progress.toMutableMap()
        progress[block.id] = (progress[block.id] ?: BlockProgress()).copy(
            done = true,
            roundIndex = state.roundIndex,
            slotIndex = 0,
            pendingOptionalRound = false
        )
        val nextIndex = nextUnfinishedBlockIndex(state.blocks, progress, state.blockIndex)
        if (nextIndex == null) {
            return Transition(
                state.copy(
                    progress = progress,
                    status = SessionStatus.COMPLETED,
                    pendingOptionalRound = false,
                    finishedAt = action.wallNow,
                    rest = null
                ),
                event = FsmEvent.SessionFinished
            )
        }
        val nextBlock = state.blocks[nextIndex]
        val saved = progress[nextBlock.id]
        val nextRound = (saved?.roundIndex ?: 0).coerceIn(0, (nextBlock.roundsMax - 1).coerceAtLeast(0))
        val nextSlot = (saved?.slotIndex ?: 0).coerceIn(0, (nextBlock.slots.size - 1).coerceAtLeast(0))
        return Transition(
            state.copy(
                blockIndex = nextIndex,
                roundIndex = nextRound,
                slotIndex = nextSlot,
                clusterStage = 0,
                clusterReps = emptyList(),
                progress = progress,
                pendingOptionalRound = saved?.pendingOptionalRound ?: false
            ),
            event = FsmEvent.BlockFinished(block.id)
        )
    }

    private fun jumpToBlock(state: ExecutionState, blockId: String): Transition {
        val index = state.blocks.indexOfFirst { it.id == blockId }
        if (index < 0 || index == state.blockIndex) return Transition(state)
        val target = state.blocks[index]
        if (target.slots.isEmpty()) return Transition(state)

        // 保存当前块的精确槽位与弹性轮状态，跳回时不丢失进度
        val progress = state.progress.toMutableMap()
        state.currentBlock?.let { current ->
            val cur = progress[current.id] ?: BlockProgress()
            progress[current.id] = cur.copy(
                roundIndex = state.roundIndex,
                slotIndex = state.slotIndex,
                pendingOptionalRound = state.pendingOptionalRound
            )
        }

        val saved = progress[blockId]
        val round = (saved?.roundIndex ?: 0).coerceIn(0, (target.roundsMax - 1).coerceAtLeast(0))
        val slot = (saved?.slotIndex ?: 0).coerceIn(0, (target.slots.size - 1).coerceAtLeast(0))
        return Transition(
            state.copy(
                blockIndex = index,
                roundIndex = round,
                slotIndex = slot,
                clusterStage = 0,
                clusterReps = emptyList(),
                progress = progress,
                pendingOptionalRound = saved?.pendingOptionalRound ?: false,
                rest = null
            )
        )
    }
}
