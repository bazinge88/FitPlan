package com.suyi.fit.domain.fsm

import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.PlanBlock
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
 * - 自由训练：支持任意跳组（不记录完成/容量/PR）、提前结束当前块、跳过/恢复整块、
 *   临时增减组数与调整动作顺序。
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
            val isWarmup: Boolean = false,
            val rpe: Int? = null
        ) : Action

        data class AdjustRest(val deltaSec: Int, val elapsedNow: Long, val wallNow: Long) : Action
        data object SkipRest : Action
        data object AddExtraRound : Action
        data class FinishBlockNow(val elapsedNow: Long, val wallNow: Long) : Action
        data class SkipCurrentSet(val elapsedNow: Long, val wallNow: Long) : Action
        data class SkipBlock(val blockId: String, val wallNow: Long) : Action
        data object ResumeFirstSkippedBlock : Action
        data class AddTargetRounds(val blockId: String, val delta: Int) : Action
        data class SetTargetRounds(val blockId: String, val newRounds: Int, val wallNow: Long) : Action
        data class MoveBlock(val blockId: String, val delta: Int) : Action
        data class ReorderBlocks(val orderedBlockIds: List<String>) : Action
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
        is Action.SkipCurrentSet -> skipCurrentSet(state, action)
        is Action.SkipBlock -> skipBlock(state, action)
        Action.ResumeFirstSkippedBlock -> resumeFirstSkippedBlock(state)
        is Action.AddTargetRounds -> addTargetRounds(state, action)
        is Action.SetTargetRounds -> setTargetRounds(state, action)
        is Action.MoveBlock -> moveBlock(state, action)
        is Action.ReorderBlocks -> reorderBlocks(state, action)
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
                    awaitingSkippedDecision = false,
                    finishedAt = action.wallNow,
                    rest = null
                ),
                event = FsmEvent.SessionFinished
            )
        } else {
            Transition(state)
        }
        is Action.Abort -> if (state.status.isOpen) {
            Transition(
                state.copy(
                    status = SessionStatus.ABORTED,
                    awaitingSkippedDecision = false,
                    finishedAt = action.wallNow,
                    rest = null
                )
            )
        } else {
            Transition(state)
        }
    }

    private val SessionStatus.isOpen: Boolean
        get() = this == SessionStatus.ACTIVE || this == SessionStatus.PAUSED

    /** 组合标签：取首槽位编码的字母前缀（A1 -> A组，4A -> 4组，1 -> 1组）。 */
    internal fun blockLabelOf(block: PlanBlock): String {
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
        val activeState = if (state.pendingOptionalRound || state.awaitingSkippedDecision) {
            val updated = state.progress.toMutableMap()
            updated[block.id] = (updated[block.id] ?: BlockProgress()).copy(
                pendingOptionalRound = false,
                skipped = false
            )
            state.copy(pendingOptionalRound = false, awaitingSkippedDecision = false, progress = updated)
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
            isWarmup = false,
            rpe = action.rpe?.coerceIn(1, 10)
        )

        return advanceAfterSet(
            state = activeState.copy(clusterStage = 0, clusterReps = emptyList()),
            blockId = block.id,
            elapsedNow = action.elapsedNow,
            wallNow = action.wallNow,
            draft = draft,
            skippedSet = false
        )
    }

    private fun skipCurrentSet(state: ExecutionState, action: Action.SkipCurrentSet): Transition {
        if (state.status != SessionStatus.ACTIVE) return Transition(state)
        val block = state.currentBlock ?: return Transition(state)
        if (state.currentSlot == null) return Transition(state)

        val cleaned = state.copy(
            clusterStage = 0,
            clusterReps = emptyList(),
            pendingOptionalRound = false,
            awaitingSkippedDecision = false,
            rest = null
        )
        return advanceAfterSet(
            state = cleaned,
            blockId = block.id,
            elapsedNow = action.elapsedNow,
            wallNow = action.wallNow,
            draft = null,
            skippedSet = true
        )
    }

    private fun advanceAfterSet(
        state: ExecutionState,
        blockId: String,
        elapsedNow: Long,
        wallNow: Long,
        draft: SetDraft?,
        skippedSet: Boolean
    ): Transition {
        val block = state.currentBlock ?: return Transition(state, draft)
        val progress = state.progress.toMutableMap()
        val existing = progress[blockId] ?: BlockProgress()
        val nextLogged = existing.setsLogged + if (skippedSet) 0 else 1
        val nextSkipped = existing.setsSkipped + if (skippedSet) 1 else 0

        // 组内还有下一个动作（超级组 / 三连组轮转）
        if (state.slotIndex < block.slots.size - 1) {
            val nextSlot = state.slotIndex + 1
            progress[blockId] = existing.copy(
                roundIndex = state.roundIndex,
                slotIndex = nextSlot,
                setsLogged = nextLogged,
                setsSkipped = nextSkipped,
                pendingOptionalRound = false,
                skipped = false
            )
            return Transition(
                state.copy(slotIndex = nextSlot, progress = progress, rest = null),
                draft,
                if (skippedSet) FsmEvent.SetSkipped else null
            )
        }

        val nextRound = state.roundIndex + 1
        val roundRest = if (skippedSet) {
            null
        } else {
            RestState(
                kind = RestKind.ROUND_REST,
                durationSec = block.restAfterRoundSec,
                targetElapsedMs = elapsedNow + block.restAfterRoundSec * 1_000L,
                wallDeadlineMs = wallNow + block.restAfterRoundSec * 1_000L
            )
        }

        return when {
            nextRound < block.roundsMin -> {
                progress[blockId] = existing.copy(
                    roundIndex = nextRound,
                    slotIndex = 0,
                    setsLogged = nextLogged,
                    setsSkipped = nextSkipped,
                    pendingOptionalRound = false,
                    skipped = false
                )
                Transition(
                    state.copy(
                        roundIndex = nextRound,
                        slotIndex = 0,
                        progress = progress,
                        rest = roundRest
                    ),
                    draft,
                    if (skippedSet) FsmEvent.SetSkipped else FsmEvent.RestStarted
                )
            }

            nextRound < block.roundsMax -> {
                progress[blockId] = existing.copy(
                    roundIndex = nextRound,
                    slotIndex = 0,
                    setsLogged = nextLogged,
                    setsSkipped = nextSkipped,
                    pendingOptionalRound = true,
                    skipped = false
                )
                // 弹性轮次到达 roundsMin 后立即开始轮间休息（跳过组则直接弹出选择）
                Transition(
                    state.copy(
                        roundIndex = nextRound,
                        slotIndex = 0,
                        progress = progress,
                        pendingOptionalRound = true,
                        rest = roundRest
                    ),
                    draft,
                    if (skippedSet) FsmEvent.SetSkipped else FsmEvent.RestStarted
                )
            }

            else -> {
                progress[blockId] = existing.copy(
                    roundIndex = state.roundIndex,
                    slotIndex = 0,
                    setsLogged = nextLogged,
                    setsSkipped = nextSkipped,
                    pendingOptionalRound = false,
                    skipped = false
                )
                finishCurrentBlock(
                    state = state.copy(progress = progress),
                    elapsedNow = elapsedNow,
                    wallNow = wallNow,
                    draft = draft,
                    withRest = !skippedSet
                )
            }
        }
    }

    private fun nextUnfinishedBlockIndex(
        blocks: List<PlanBlock>,
        progress: Map<String, BlockProgress>,
        currentIndex: Int
    ): Int? {
        if (blocks.isEmpty()) return null
        val order = ((currentIndex + 1) until blocks.size) + (0 until currentIndex)
        return order.firstOrNull { idx ->
            val candidate = blocks[idx]
            val p = progress[candidate.id]
            candidate.slots.isNotEmpty() && p?.done != true && p?.skipped != true
        }
    }

    private fun finishCurrentBlock(
        state: ExecutionState,
        elapsedNow: Long,
        wallNow: Long,
        draft: SetDraft?,
        withRest: Boolean
    ): Transition {
        val block = state.currentBlock ?: return Transition(state, draft)
        val progress = state.progress.toMutableMap()
        progress[block.id] = (progress[block.id] ?: BlockProgress()).copy(
            done = true,
            skipped = false,
            slotIndex = 0,
            pendingOptionalRound = false
        )
        return moveToNextOrFinish(state, progress, block, elapsedNow, wallNow, draft, withRest, isSkip = false)
    }

    private fun moveToNextOrFinish(
        state: ExecutionState,
        progress: MutableMap<String, BlockProgress>,
        originBlock: PlanBlock,
        elapsedNow: Long,
        wallNow: Long,
        draft: SetDraft?,
        withRest: Boolean,
        isSkip: Boolean
    ): Transition {
        val nextIndex = nextUnfinishedBlockIndex(state.blocks, progress, state.blockIndex)

        if (nextIndex == null) {
            val hasSkipped = state.blocks.any { it.slots.isNotEmpty() && progress[it.id]?.skipped == true }
            if (hasSkipped) {
                return Transition(
                    state.copy(
                        progress = progress,
                        pendingOptionalRound = false,
                        awaitingSkippedDecision = true,
                        rest = null
                    ),
                    draft,
                    FsmEvent.AwaitingSkippedDecision
                )
            }
            return Transition(
                state.copy(
                    progress = progress,
                    status = SessionStatus.COMPLETED,
                    pendingOptionalRound = false,
                    awaitingSkippedDecision = false,
                    finishedAt = wallNow,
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
        val rest = if (withRest) {
            RestState(
                kind = RestKind.ROUND_REST,
                durationSec = originBlock.restAfterRoundSec,
                targetElapsedMs = elapsedNow + originBlock.restAfterRoundSec * 1_000L,
                wallDeadlineMs = wallNow + originBlock.restAfterRoundSec * 1_000L
            )
        } else {
            null
        }
        return Transition(
            state.copy(
                blockIndex = nextIndex,
                roundIndex = nextRound,
                slotIndex = nextSlot,
                clusterStage = 0,
                clusterReps = emptyList(),
                progress = progress,
                pendingOptionalRound = saved?.pendingOptionalRound ?: false,
                awaitingSkippedDecision = false,
                rest = rest
            ),
            draft,
            if (isSkip) FsmEvent.BlockSkipped(originBlock.id) else FsmEvent.BlockFinished(originBlock.id)
        )
    }

    private fun adjustRest(state: ExecutionState, action: Action.AdjustRest): Transition {
        val rest = state.rest ?: return Transition(state)
        val extended = rest.extend(action.deltaSec, action.elapsedNow, action.wallNow)
        val remaining = extended.remainingMs(action.elapsedNow, action.wallNow)
        return Transition(state.copy(rest = if (remaining <= 0L) null else extended))
    }

    private fun addExtraRound(state: ExecutionState): Transition {
        val block = state.currentBlock ?: return Transition(state)
        if (!state.pendingOptionalRound) {
            // 若不在弹性轮选择态，直接给当前块加 1 组并解锁执行
            return addTargetRounds(state, Action.AddTargetRounds(block.id, 1))
        }
        if (state.roundIndex >= block.roundsMax) {
            return addTargetRounds(state, Action.AddTargetRounds(block.id, 1))
        }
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
        if (state.status != SessionStatus.ACTIVE) return Transition(state)
        val block = state.currentBlock ?: return Transition(state)
        val progress = state.progress.toMutableMap()
        progress[block.id] = (progress[block.id] ?: BlockProgress()).copy(
            done = true,
            skipped = false,
            roundIndex = state.roundIndex,
            slotIndex = 0,
            pendingOptionalRound = false
        )
        val cleaned = state.copy(
            clusterStage = 0,
            clusterReps = emptyList(),
            pendingOptionalRound = false
        )
        return moveToNextOrFinish(
            state = cleaned,
            progress = progress,
            originBlock = block,
            elapsedNow = action.elapsedNow,
            wallNow = action.wallNow,
            draft = null,
            withRest = false,
            isSkip = false
        )
    }

    private fun skipBlock(state: ExecutionState, action: Action.SkipBlock): Transition {
        if (state.status != SessionStatus.ACTIVE) return Transition(state)
        val targetIndex = state.blocks.indexOfFirst { it.id == action.blockId }
        if (targetIndex < 0) return Transition(state)
        val targetBlock = state.blocks[targetIndex]
        val progress = state.progress.toMutableMap()
        val existing = progress[targetBlock.id] ?: BlockProgress()

        if (targetIndex == state.blockIndex) {
            progress[targetBlock.id] = existing.copy(
                roundIndex = state.roundIndex,
                slotIndex = state.slotIndex,
                pendingOptionalRound = state.pendingOptionalRound,
                done = false,
                skipped = true
            )
            val cleaned = state.copy(
                clusterStage = 0,
                clusterReps = emptyList(),
                pendingOptionalRound = false,
                rest = null
            )
            return moveToNextOrFinish(
                state = cleaned,
                progress = progress,
                originBlock = targetBlock,
                elapsedNow = 0L,
                wallNow = action.wallNow,
                draft = null,
                withRest = false,
                isSkip = true
            )
        } else {
            progress[targetBlock.id] = existing.copy(done = false, skipped = true)
            return Transition(state.copy(progress = progress), event = FsmEvent.BlockSkipped(targetBlock.id))
        }
    }

    private fun resumeFirstSkippedBlock(state: ExecutionState): Transition {
        val skippedBlock = state.blocks.firstOrNull {
            it.slots.isNotEmpty() && state.progress[it.id]?.skipped == true
        } ?: return Transition(state.copy(awaitingSkippedDecision = false))
        return jumpToBlock(state.copy(awaitingSkippedDecision = false), skippedBlock.id)
    }

    private fun addTargetRounds(state: ExecutionState, action: Action.AddTargetRounds): Transition {
        if (action.delta <= 0) return Transition(state)
        val idx = state.blocks.indexOfFirst { it.id == action.blockId }
        if (idx < 0) return Transition(state)
        val block = state.blocks[idx]
        val newMax = (block.roundsMax + action.delta).coerceIn(1, Invariants.MAX_ROUNDS)
        val newMin = if (block.roundsMin == block.roundsMax) newMax else block.roundsMin.coerceAtMost(newMax)
        val updatedBlock = block.copy(roundsMin = newMin, roundsMax = newMax)
        val updatedBlocks = state.blocks.toMutableList().apply { set(idx, updatedBlock) }
        val progress = state.progress.toMutableMap()
        val existing = progress[block.id] ?: BlockProgress()

        if (idx == state.blockIndex) {
            val nextRound = if (existing.done) block.roundsMax.coerceAtMost(newMax - 1) else state.roundIndex
            progress[block.id] = existing.copy(
                roundIndex = nextRound,
                pendingOptionalRound = false,
                done = false,
                skipped = false
            )
            return Transition(
                state.copy(
                    blocks = updatedBlocks,
                    roundIndex = nextRound,
                    pendingOptionalRound = false,
                    awaitingSkippedDecision = false,
                    progress = progress
                )
            )
        } else {
            progress[block.id] = existing.copy(done = false)
            return Transition(state.copy(blocks = updatedBlocks, progress = progress))
        }
    }

    private fun setTargetRounds(state: ExecutionState, action: Action.SetTargetRounds): Transition {
        val target = action.newRounds.coerceIn(1, Invariants.MAX_ROUNDS)
        val idx = state.blocks.indexOfFirst { it.id == action.blockId }
        if (idx < 0) return Transition(state)
        val block = state.blocks[idx]
        val updatedBlock = block.copy(roundsMin = target, roundsMax = target)
        val updatedBlocks = state.blocks.toMutableList().apply { set(idx, updatedBlock) }
        val progress = state.progress.toMutableMap()
        val existing = progress[block.id] ?: BlockProgress()

        if (idx != state.blockIndex) {
            val adjustedRound = existing.roundIndex.coerceIn(0, target - 1)
            progress[block.id] = existing.copy(
                roundIndex = adjustedRound,
                pendingOptionalRound = false,
                done = existing.done && existing.roundIndex >= target
            )
            return Transition(state.copy(blocks = updatedBlocks, progress = progress))
        }

        // 若目标轮数已小于等于当前已推进轮次（或处于弹性待选且 target <= roundIndex），直接结束当前块（不写入虚假组）
        if (state.roundIndex >= target) {
            return finishBlockNow(
                state.copy(blocks = updatedBlocks),
                Action.FinishBlockNow(0L, action.wallNow)
            )
        }

        progress[block.id] = existing.copy(
            roundIndex = state.roundIndex,
            pendingOptionalRound = false,
            done = false
        )
        return Transition(
            state.copy(
                blocks = updatedBlocks,
                pendingOptionalRound = false,
                progress = progress
            )
        )
    }

    private fun moveBlock(state: ExecutionState, action: Action.MoveBlock): Transition {
        val idx = state.blocks.indexOfFirst { it.id == action.blockId }
        val target = idx + action.delta
        if (idx < 0 || target !in state.blocks.indices) return Transition(state)
        val reordered = state.blocks.toMutableList()
        val item = reordered.removeAt(idx)
        reordered.add(target, item)
        val currentId = state.currentBlock?.id
        val newBlockIndex = reordered.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        return Transition(state.copy(blocks = reordered, blockIndex = newBlockIndex))
    }

    private fun reorderBlocks(state: ExecutionState, action: Action.ReorderBlocks): Transition {
        if (action.orderedBlockIds.size != state.blocks.size) return Transition(state)
        val byId = state.blocks.associateBy { it.id }
        val reordered = action.orderedBlockIds.mapNotNull { byId[it] }
        if (reordered.size != state.blocks.size) return Transition(state)
        val currentId = state.currentBlock?.id
        val newBlockIndex = reordered.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        return Transition(state.copy(blocks = reordered, blockIndex = newBlockIndex))
    }

    private fun jumpToBlock(state: ExecutionState, blockId: String): Transition {
        val index = state.blocks.indexOfFirst { it.id == blockId }
        if (index < 0) return Transition(state)
        if (index == state.blockIndex && !state.awaitingSkippedDecision && state.progress[blockId]?.skipped != true) {
            return Transition(state)
        }
        val target = state.blocks[index]
        if (target.slots.isEmpty()) return Transition(state)

        // 保存当前块的精确槽位与弹性轮状态，跳回时不丢失进度
        val progress = state.progress.toMutableMap()
        if (index != state.blockIndex) {
            state.currentBlock?.let { current ->
                val cur = progress[current.id] ?: BlockProgress()
                progress[current.id] = cur.copy(
                    roundIndex = state.roundIndex,
                    slotIndex = state.slotIndex,
                    pendingOptionalRound = state.pendingOptionalRound
                )
            }
        }

        val saved = progress[blockId]
        var updatedBlocks = state.blocks
        var round = (saved?.roundIndex ?: 0).coerceIn(0, (target.roundsMax - 1).coerceAtLeast(0))
        var slot = (saved?.slotIndex ?: 0).coerceIn(0, (target.slots.size - 1).coerceAtLeast(0))

        // 若用户显式回到一个"已标记完成"的块，自动解锁并追加 1 轮供继续加练
        if (saved?.done == true) {
            val expandedMax = (target.roundsMax + 1).coerceAtMost(Invariants.MAX_ROUNDS)
            val expanded = target.copy(
                roundsMin = if (target.roundsMin == target.roundsMax) expandedMax else target.roundsMin,
                roundsMax = expandedMax
            )
            updatedBlocks = state.blocks.toMutableList().apply { set(index, expanded) }
            round = (target.roundsMax).coerceIn(0, expandedMax - 1)
            slot = 0
        }

        progress[blockId] = (saved ?: BlockProgress()).copy(
            roundIndex = round,
            slotIndex = slot,
            done = false,
            skipped = false,
            pendingOptionalRound = if (saved?.done == true) false else (saved?.pendingOptionalRound ?: false)
        )

        return Transition(
            state.copy(
                blocks = updatedBlocks,
                blockIndex = index,
                roundIndex = round,
                slotIndex = slot,
                clusterStage = 0,
                clusterReps = emptyList(),
                progress = progress,
                pendingOptionalRound = progress[blockId]?.pendingOptionalRound ?: false,
                awaitingSkippedDecision = false,
                rest = null
            )
        )
    }
}
