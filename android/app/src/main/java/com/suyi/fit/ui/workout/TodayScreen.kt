package com.suyi.fit.ui.workout

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suyi.fit.data.FitnessSettings
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.PlanSlot
import com.suyi.fit.domain.SessionStatus
import com.suyi.fit.domain.WeightRecommendation
import com.suyi.fit.domain.fsm.ExecutionState
import com.suyi.fit.platform.Haptics
import com.suyi.fit.platform.MonotonicClock
import com.suyi.fit.ui.components.FitCard
import com.suyi.fit.ui.components.FitIcon
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.IconAction
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.ScreenActiveEffect
import com.suyi.fit.ui.components.SectionHeader
import com.suyi.fit.ui.components.SegmentedControl
import com.suyi.fit.ui.components.SignalButton
import com.suyi.fit.ui.components.StatTile
import com.suyi.fit.ui.components.StepButton
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens
import com.suyi.fit.ui.theme.numericStyle
import com.suyi.fit.ui.video.VideoAnalysisTarget
import kotlinx.coroutines.delay

@Composable
fun TodayScreen(
    vm: WorkoutViewModel,
    haptics: Haptics,
    onOpenAi: () -> Unit,
    onOpenVideo: (VideoAnalysisTarget, ((Int) -> Unit)?) -> Unit,
    onOpenSettings: () -> Unit,
    appliedVideoReps: Pair<String, Int>? = null,
    onConsumeAppliedVideoReps: () -> Unit = {}
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    ScreenActiveEffect(vm::setActive)
    val execution = ui.execution
    val currentSlotId = execution?.currentSlot?.id
    val nowMs = vm.clock.wallClockMs()
    var editingDayId by remember { mutableStateOf<String?>(null) }
    var endDialogOpen by remember { mutableStateOf(false) }
    var addDayDialogOpen by remember { mutableStateOf(false) }
    var blockFreedomOpen by remember { mutableStateOf(false) }

    val view = LocalView.current
    val keepOnActive = ui.keepScreenOn && execution?.status == SessionStatus.ACTIVE
    DisposableEffect(view, keepOnActive) {
        view.keepScreenOn = keepOnActive
        onDispose { view.keepScreenOn = false }
    }

    Box(Modifier.fillMaxSize()) {
        when {
            ui.loading -> LoadingPane()

            execution == null -> TodayHome(
                days = ui.days,
                settings = ui.settings,
                suggestion = ui.suggestion,
                weekSessions = ui.weekSessions,
                weekVolumeKg = ui.weekVolumeKg,
                weekStreak = ui.weekStreak,
                lastTrainedByDay = ui.lastTrainedByDay,
                nowMs = nowMs,
                onStart = vm::startDay,
                onEdit = { editingDayId = it },
                onAddDay = { addDayDialogOpen = true },
                onOpenAi = onOpenAi,
                onOpenSettings = onOpenSettings
            )

            else -> ExecutionPane(
                state = execution,
                resumeBanner = ui.resumeBanner,
                keepScreenOn = ui.keepScreenOn,
                undoEntry = ui.undoEntry,
                lastHint = ui.lastHint,
                weightRecommendation = ui.weightRecommendation,
                prHint = ui.prHint,
                settings = ui.settings,
                isoTimer = ui.isoTimer,
                clock = vm.clock,
                onToggleKeepScreenOn = vm::toggleKeepScreenOn,
                onPause = vm::pauseSession,
                onResume = vm::resumeSession,
                onRequestEnd = { endDialogOpen = true },
                onComplete = vm::completeSet,
                onSkipSet = vm::skipCurrentSet,
                onUndo = vm::undoLastAction,
                onToggleIso = { currentSlotId?.let(vm::toggleIsoTimer) },
                onResetIso = { currentSlotId?.let(vm::resetIsoTimer) },
                onAdjustIso = { delta -> currentSlotId?.let { vm.adjustIsoSeconds(it, delta) } },
                onSetIso = { sec -> currentSlotId?.let { vm.setIsoSeconds(it, sec) } },
                onIsoTargetReached = { currentSlotId?.let(vm::onIsoTargetReached) },
                onAdjustRest = vm::adjustRest,
                onSkipRest = vm::skipRest,
                onRestElapsed = vm::onRestElapsed,
                onAddRound = vm::addExtraRound,
                onFinishBlock = vm::finishBlockNow,
                onResumeSkipped = vm::resumeFirstSkippedBlock,
                onFinishSession = vm::finishSessionManually,
                onOpenFreedom = { blockFreedomOpen = true },
                onOpenAi = onOpenAi,
                onOpenVideo = onOpenVideo,
                appliedVideoReps = appliedVideoReps,
                onConsumeAppliedVideoReps = onConsumeAppliedVideoReps,
                onPeek = vm::openPeek,
                onSwitch = vm::openSwitchSheet
            )
        }

        ui.message?.let { message ->
            MessageBar(message = message, onDismiss = vm::consumeMessage, modifier = Modifier.align(Alignment.BottomCenter))
        }
    }

    if (endDialogOpen && execution != null) {
        val logged = execution.totalSetsLogged
        AlertDialog(
            onDismissRequest = { endDialogOpen = false },
            containerColor = FitColors.SurfaceHigh,
            title = { Text("结束本次训练？", color = FitColors.TextPrimary) },
            text = {
                Text(
                    text = if (logged > 0) "已记录 " + logged + " 组。保存训练会计入统计。测试记录仅保留明细，可在记录页恢复。" else "尚未记录正式组，确认放弃本次训练？",
                    color = FitColors.TextSecondary
                )
            },
            confirmButton = {
                if (logged > 0) {
                    TextButton(onClick = {
                        endDialogOpen = false
                        vm.finishSessionManually()
                    }) { Text("保存训练", color = FitColors.Signal) }
                } else {
                    TextButton(onClick = {
                        endDialogOpen = false
                        vm.abortSession()
                    }) { Text("放弃", color = FitColors.Danger) }
                }
            },
            dismissButton = {
                Row {
                    if (logged > 0) {
                        TextButton(onClick = {
                            endDialogOpen = false
                            vm.abortSession()
                        }) { Text("记为测试", color = FitColors.TextSecondary) }
                    }
                    TextButton(onClick = { endDialogOpen = false }) {
                        Text("继续练", color = FitColors.TextSecondary)
                    }
                }
            }
        )
    }

    ui.summary?.let { summary ->
        SessionSummarySheet(summary = summary, onDismiss = vm::dismissSummary)
    }

    if (ui.switchSheetOpen && execution != null) {
        SwitchBlockSheet(
            days = ui.days,
            sessionBlocks = execution.blocks,
            currentDayId = execution.dayId,
            currentDayTitle = execution.dayTitle,
            currentBlockId = execution.currentBlock?.id,
            progress = execution.progress,
            onJumpBlock = vm::jumpToBlock,
            onSkipBlock = vm::skipBlock,
            onMoveBlock = { blockId, delta -> vm.moveSessionBlock(blockId, delta) },
            onSyncToTemplate = vm::syncSessionLayoutToTemplate,
            onSwitchDay = vm::switchDay,
            onDismiss = vm::closeSwitchSheet
        )
    }

    val freedomBlock = execution?.currentBlock
    if (blockFreedomOpen && execution != null && freedomBlock != null) {
        BlockFreedomSheet(
            state = execution,
            block = freedomBlock,
            onSkipSet = {
                blockFreedomOpen = false
                vm.skipCurrentSet()
            },
            onSkipBlock = {
                blockFreedomOpen = false
                vm.skipBlock(freedomBlock.id)
            },
            onFinishBlock = {
                blockFreedomOpen = false
                vm.finishBlockNow()
            },
            onSetRounds = { rounds, syncTemplate ->
                vm.setTargetRounds(freedomBlock.id, rounds, syncTemplate)
            },
            onAddRounds = { delta, syncTemplate ->
                vm.addTargetRounds(freedomBlock.id, delta, syncTemplate)
            },
            onOpenSwitch = {
                blockFreedomOpen = false
                vm.openSwitchSheet()
            },
            onDismiss = { blockFreedomOpen = false }
        )
    }

    ui.peek?.let { peek ->
        ExercisePeekSheet(peek = peek, haptics = haptics, onDismiss = vm::closePeek)
    }

    editingDayId?.let { id ->
        val dayIndex = ui.days.indexOfFirst { it.id == id }
        val day = ui.days.getOrNull(dayIndex)
        if (day != null) {
            TemplateEditSheet(
                day = day,
                canArchiveDay = ui.days.size > 1,
                canMoveDayUp = dayIndex > 0,
                canMoveDayDown = dayIndex < ui.days.lastIndex,
                allExercises = ui.allExercises,
                onDismiss = { editingDayId = null },
                onUpdateDayMeta = { title, subtitle -> vm.updateDayMeta(day.id, title, subtitle) },
                onMoveDay = { delta -> vm.moveDay(day.id, delta) },
                onArchiveDay = { vm.archiveDay(day.id) { editingDayId = null } },
                onAddBlock = { type, rMin, rMax, rest -> vm.addBlock(day.id, type, rMin, rMax, rest) },
                onUpdateBlockConfig = vm::updateBlockConfig,
                onMoveBlock = { blockId, delta -> vm.moveBlock(day.id, blockId, delta) },
                onDeleteBlock = vm::deleteBlock,
                onSlotWeight = vm::editSlotWeight,
                onDeleteSlot = vm::deleteSlot,
                onAddSlotFromMaster = vm::addSlotFromMaster,
                onAddCustomExercise = vm::addCustomExercise,
                onUpdateSlotDetails = vm::updateSlotDetails
            )
        }
    }

    if (addDayDialogOpen) {
        CreateDayDialog(
            onDismiss = { addDayDialogOpen = false },
            onConfirm = { title, subtitle ->
                addDayDialogOpen = false
                vm.createDay(title, subtitle) { newDayId -> editingDayId = newDayId }
            }
        )
    }
}

@Composable
private fun CreateDayDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var subtitle by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FitColors.SurfaceHigh,
        title = { Text("新建训练日", color = FitColors.TextPrimary) },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(40) },
                    singleLine = true,
                    label = { Text("训练日名称（如：腿部 B）") }
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = subtitle,
                    onValueChange = { subtitle = it.take(60) },
                    singleLine = true,
                    label = { Text("副标题（可选）") }
                )
            }
        },
        confirmButton = {
            TextButton(enabled = title.isNotBlank(), onClick = { onConfirm(title.trim(), subtitle.trim()) }) {
                Text("创建并编辑", color = FitColors.Signal)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = FitColors.TextSecondary) }
        }
    )
}

@Composable
private fun LoadingPane() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        MicroLabel("准备今日计划…")
    }
}

@Composable
private fun ExecutionPane(
    state: ExecutionState,
    resumeBanner: Boolean,
    keepScreenOn: Boolean,
    undoEntry: SessionUndoEntry?,
    lastHint: String?,
    weightRecommendation: WeightRecommendation?,
    prHint: String?,
    settings: FitnessSettings,
    isoTimer: IsometricTimerState,
    clock: MonotonicClock,
    onToggleKeepScreenOn: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRequestEnd: () -> Unit,
    onComplete: (Double?, Int?, Int?, Double?, Boolean, Int?) -> Unit,
    onSkipSet: () -> Unit,
    onUndo: () -> Unit,
    onToggleIso: () -> Unit,
    onResetIso: () -> Unit,
    onAdjustIso: (Int) -> Unit,
    onSetIso: (Int) -> Unit,
    onIsoTargetReached: () -> Unit,
    onAdjustRest: (Int) -> Unit,
    onSkipRest: () -> Unit,
    onRestElapsed: () -> Unit,
    onAddRound: () -> Unit,
    onFinishBlock: () -> Unit,
    onResumeSkipped: () -> Unit,
    onFinishSession: () -> Unit,
    onOpenFreedom: () -> Unit,
    onOpenAi: () -> Unit,
    onOpenVideo: (VideoAnalysisTarget, ((Int) -> Unit)?) -> Unit,
    appliedVideoReps: Pair<String, Int>? = null,
    onConsumeAppliedVideoReps: () -> Unit = {},
    onPeek: (String) -> Unit,
    onSwitch: () -> Unit
) {
    val block = state.currentBlock
    val slot = state.currentSlot
    val paused = state.status == SessionStatus.PAUSED
    val rest = state.rest
    val nextLabel = block?.let { b -> slot?.let { s -> s.code + " " + s.name + " · " + s.targetLabel } }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = FitDimens.ScreenPadding)
    ) {
        Spacer(Modifier.height(8.dp))
        ExecutionTopBar(
            state = state,
            paused = paused,
            keepScreenOn = keepScreenOn,
            onToggleKeepScreenOn = onToggleKeepScreenOn,
            onPause = onPause,
            onResume = onResume,
            onSkipSet = onSkipSet,
            onOpenFreedom = onOpenFreedom,
            onOpenAi = onOpenAi,
            onSwitch = onSwitch,
            onRequestEnd = onRequestEnd
        )
        Spacer(Modifier.height(FitDimens.GapSm))

        val header: @Composable () -> Unit = {
            if (resumeBanner || paused) {
                FitCard(
                    background = FitColors.SurfaceHigh,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (paused) "训练已暂停" else "上次训练未完成",
                                style = MaterialTheme.typography.titleSmall,
                                color = FitColors.Signal
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "进度已保存，继续上次的动作",
                                style = MaterialTheme.typography.bodySmall,
                                color = FitColors.TextSecondary
                            )
                        }
                        GhostButton(text = "继续", modifier = Modifier.width(84.dp), onClick = onResume)
                    }
                }
                Spacer(Modifier.height(FitDimens.GapSm))
            }

            if (state.awaitingSkippedDecision && state.skippedBlockCount > 0) {
                SkippedDecisionCard(
                    skippedCount = state.skippedBlockCount,
                    canFinish = state.totalSetsLogged > 0,
                    onResumeSkipped = onResumeSkipped,
                    onFinishSession = onFinishSession,
                    onRequestEnd = onRequestEnd
                )
                Spacer(Modifier.height(FitDimens.GapSm))
            }

            if (block != null) {
                BlockCard(block = block, state = state, onOpenFreedom = onOpenFreedom)
                Spacer(Modifier.height(FitDimens.GapSm))
            }

            if (rest != null) {
                RestBar(
                    rest = rest,
                    clock = clock,
                    nextLabel = nextLabel,
                    onAdjust = onAdjustRest,
                    onSkip = onSkipRest,
                    onElapsed = onRestElapsed,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(FitDimens.GapSm))
            }

            AnimatedVisibility(
                visible = undoEntry != null,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 }
            ) {
                undoEntry?.let { entry ->
                    Column {
                        UndoBar(entry = entry, onUndo = onUndo)
                        Spacer(Modifier.height(FitDimens.GapSm))
                    }
                }
            }

            if (state.pendingOptionalRound) {
                PendingRoundCard(onAddRound = onAddRound, onFinishBlock = onFinishBlock)
                Spacer(Modifier.height(FitDimens.GapSm))
            }

        }
        if (slot != null && block != null) {
            SetLoggerPanel(
                header = header,
                onSwitch = onSwitch,
                onResume = onResume,
                slot = slot,
                block = block,
                execution = state,
                clock = clock,
                isoTimer = isoTimer,
                lastHint = lastHint,
                weightRecommendation = weightRecommendation,
                prHint = prHint,
                barWeightKg = settings.barWeightKg,
                availablePlatesKg = settings.availablePlatesKg,
                onToggleIso = onToggleIso,
                onResetIso = onResetIso,
                onAdjustIso = onAdjustIso,
                onSetIso = onSetIso,
                onIsoTargetReached = onIsoTargetReached,
                onComplete = onComplete,
                onSkipSet = onSkipSet,
                onOpenVideo = { applyReps ->
                    onOpenVideo(
                        VideoAnalysisTarget(
                            exerciseId = slot.exerciseId,
                            exerciseName = slot.name,
                            sessionId = state.sessionId
                        ),
                        applyReps
                    )
                },
                appliedVideoReps = appliedVideoReps,
                onConsumeAppliedVideoReps = onConsumeAppliedVideoReps,
                onPeek = { onPeek(slot.exerciseId) },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Column(Modifier.verticalScroll(rememberScrollState())) { header() }
        }
    }
}

@Composable
private fun ExecutionTopBar(
    state: ExecutionState,
    paused: Boolean,
    keepScreenOn: Boolean,
    onToggleKeepScreenOn: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onSkipSet: () -> Unit,
    onOpenFreedom: () -> Unit,
    onOpenAi: () -> Unit,
    onSwitch: () -> Unit,
    onRequestEnd: () -> Unit
) {
    val planned = state.setsPlanned.coerceAtLeast(1)
    val progress = (state.totalSetsLogged.toFloat() / planned.toFloat()).coerceIn(0f, 1f)
    var menuOpen by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = state.dayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = FitColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                NumericText(
                    text = state.totalSetsLogged.toString() + " / " + state.setsPlanned + " 组",
                    size = 13,
                    color = FitColors.TextSecondary,
                    weight = FontWeight.Medium
                )
            }
            IconAction(
                icon = if (paused) FitIcon.PLAY else FitIcon.PAUSE,
                contentDescription = if (paused) "继续" else "挂起",
                onClick = if (paused) onResume else onPause,
                tint = if (paused) FitColors.Signal else FitColors.TextSecondary
            )
            IconAction(
                icon = FitIcon.CLOSE,
                contentDescription = "结束训练",
                onClick = onRequestEnd,
                tint = FitColors.Danger
            )
            Box {
                IconAction(
                    icon = FitIcon.MORE,
                    contentDescription = "更多训练选项",
                    onClick = { menuOpen = true },
                    tint = FitColors.TextSecondary
                )
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    containerColor = FitColors.SurfaceHigh
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "屏幕常亮：" + if (keepScreenOn) "开" else "关",
                                color = FitColors.TextPrimary
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onToggleKeepScreenOn()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("跳过本组", color = FitColors.TextPrimary) },
                        onClick = {
                            menuOpen = false
                            onSkipSet()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("调整组数 / 结束动作", color = FitColors.TextPrimary) },
                        onClick = {
                            menuOpen = false
                            onOpenFreedom()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("顺序与切换", color = FitColors.TextPrimary) },
                        onClick = {
                            menuOpen = false
                            onSwitch()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("AI 训练助手", color = FitColors.Signal) },
                        onClick = {
                            menuOpen = false
                            onOpenAi()
                        }
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(FitColors.Hairline)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(progress)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(FitColors.Signal)
            )
        }
    }
}

@Composable
private fun BlockCard(block: PlanBlock, state: ExecutionState, onOpenFreedom: () -> Unit) {
    FitCard(onClick = onOpenFreedom) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = block.typeLabel,
                style = MaterialTheme.typography.labelLarge,
                color = FitColors.Signal
            )
            Spacer(Modifier.width(8.dp))
            NumericText(
                text = "第 " + (state.roundIndex + 1) + "/" + block.roundsMax + " 轮",
                size = 13,
                color = FitColors.TextSecondary,
                weight = FontWeight.Medium
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "调整",
                style = MaterialTheme.typography.labelMedium,
                color = FitColors.Signal
            )
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (index in 0 until block.roundsMax.coerceAtMost(10)) {
                    val dotColor = when {
                        index < state.roundIndex -> FitColors.Signal.copy(alpha = 0.4f)
                        index == state.roundIndex -> FitColors.Signal
                        else -> FitColors.Hairline
                    }
                    Box(
                        modifier = Modifier
                            .size(if (index == state.roundIndex) 8.dp else 6.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
            }
        }
        if (block.slots.size > 1) {
            Spacer(Modifier.height(FitDimens.GapXs))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                block.slots.forEachIndexed { index, slot ->
                    SlotDot(slot = slot, active = index == state.slotIndex)
                }
            }
        }
        val cue = state.currentSlot?.cueText
        if (!cue.isNullOrBlank()) {
            Spacer(Modifier.height(FitDimens.GapXs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(2.dp)
                        .height(14.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(FitColors.Signal)
                )
                Spacer(Modifier.width(FitDimens.GapXs))
                Text(
                    text = cue,
                    style = MaterialTheme.typography.bodyMedium,
                    color = FitColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SlotDot(slot: PlanSlot, active: Boolean) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(FitDimens.PillRadius))
            .background(if (active) FitColors.Signal.copy(alpha = 0.16f) else FitColors.SurfaceHigh)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(if (active) FitColors.Signal else FitColors.TextTertiary)
        )
        Spacer(Modifier.width(5.dp))
        NumericText(
            text = slot.code,
            size = 12,
            color = if (active) FitColors.Signal else FitColors.TextSecondary,
            weight = if (active) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

@Composable
private fun UndoBar(entry: SessionUndoEntry, onUndo: () -> Unit) {
    val shape = RoundedCornerShape(FitDimens.ControlRadius)
    val prefix = if (entry is SessionUndoEntry.LoggedSet) "已记 " else ""
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(FitColors.SurfaceHigh)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = prefix + entry.summary,
            style = MaterialTheme.typography.bodyMedium,
            color = FitColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .height(FitDimens.TapTarget)
                .clip(RoundedCornerShape(FitDimens.SmallRadius))
                .clickable(onClick = onUndo)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text = "撤销", style = MaterialTheme.typography.labelLarge, color = FitColors.Signal)
        }
    }
}

@Composable
private fun SkippedDecisionCard(
    skippedCount: Int,
    canFinish: Boolean,
    onResumeSkipped: () -> Unit,
    onFinishSession: () -> Unit,
    onRequestEnd: () -> Unit
) {
    FitCard(
        background = FitColors.SurfaceHigh,
        contentPadding = PaddingValues(14.dp)
    ) {
        Text(
            text = "其余动作已完成，还有 $skippedCount 个已跳过动作",
            style = MaterialTheme.typography.titleSmall,
            color = FitColors.Signal
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "可以继续回去补练，或直接完成本次训练（跳过的动作不会记入完成组数）。",
            style = MaterialTheme.typography.bodySmall,
            color = FitColors.TextSecondary
        )
        Spacer(Modifier.height(FitDimens.GapSm))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton(text = "继续已跳过动作", modifier = Modifier.weight(1f), onClick = onResumeSkipped)
            GhostButton(
                text = if (canFinish) "直接完成训练" else "结束训练",
                modifier = Modifier.weight(1f),
                onClick = if (canFinish) onFinishSession else onRequestEnd
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BlockFreedomSheet(
    state: ExecutionState,
    block: PlanBlock,
    onSkipSet: () -> Unit,
    onSkipBlock: () -> Unit,
    onFinishBlock: () -> Unit,
    onSetRounds: (Int, Boolean) -> Unit,
    onAddRounds: (Int, Boolean) -> Unit,
    onOpenSwitch: () -> Unit,
    onDismiss: () -> Unit
) {
    var syncTemplate by remember { mutableStateOf(false) }
    var targetRounds by remember(block.id, block.roundsMax) {
        androidx.compose.runtime.mutableIntStateOf(block.roundsMax)
    }
    val progress = state.progress[block.id]

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FitColors.Black
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FitDimens.ScreenPadding, vertical = 8.dp)
        ) {
            Text(
                text = "${block.typeLabel} · 自由调整",
                style = MaterialTheme.typography.headlineMedium,
                color = FitColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            MicroLabel(
                text = "当前第 ${state.roundIndex + 1}/${block.roundsMax} 轮 · 已完成 ${progress?.setsLogged ?: 0} 组" +
                    ((progress?.setsSkipped ?: 0).takeIf { it > 0 }?.let { " · 已跳过 $it 组" } ?: ""),
                color = FitColors.TextSecondary
            )
            Spacer(Modifier.height(FitDimens.GapMd))

            FitCard(background = FitColors.Surface, contentPadding = PaddingValues(14.dp)) {
                MicroLabel("目标组数（1–${Invariants.MAX_ROUNDS}）", color = FitColors.TextTertiary)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StepButton("−") {
                        if (targetRounds > 1) targetRounds--
                    }
                    NumericText(
                        text = "$targetRounds 组",
                        size = 20,
                        color = FitColors.Signal,
                        modifier = Modifier.weight(1f),
                        align = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    StepButton("+") {
                        if (targetRounds < Invariants.MAX_ROUNDS) targetRounds++
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostButton("临时 +1 组", Modifier.weight(1f)) {
                        onAddRounds(1, syncTemplate)
                        onDismiss()
                    }
                    GhostButton("临时 +2 组", Modifier.weight(1f)) {
                        onAddRounds(2, syncTemplate)
                        onDismiss()
                    }
                }
                Spacer(Modifier.height(10.dp))
                Hairline()
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "生效范围",
                        style = MaterialTheme.typography.titleSmall,
                        color = FitColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    SegmentedControl(
                        options = listOf("仅本次", "保存模板"),
                        selectedIndex = if (syncTemplate) 1 else 0,
                        onSelect = { syncTemplate = it == 1 },
                        modifier = Modifier.width(170.dp)
                    )
                }
                if (targetRounds != block.roundsMax) {
                    Spacer(Modifier.height(10.dp))
                    SignalButton(
                        text = if (syncTemplate) "设为 $targetRounds 组并更新模板" else "仅本次设为 $targetRounds 组",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            onSetRounds(targetRounds, syncTemplate)
                            onDismiss()
                        }
                    )
                }
            }

            Spacer(Modifier.height(FitDimens.GapSm))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("跳过本组", Modifier.weight(1f), onClick = onSkipSet)
                GhostButton("跳过整块", Modifier.weight(1f), onClick = onSkipBlock)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("提前结束本动作", Modifier.weight(1f), onClick = onFinishBlock)
                GhostButton("调整动作顺序", Modifier.weight(1f), onClick = onOpenSwitch)
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun PendingRoundCard(onAddRound: () -> Unit, onFinishBlock: () -> Unit) {
    FitCard(
        background = FitColors.SurfaceHigh,
        contentPadding = PaddingValues(14.dp)
    ) {
        Text(
            text = "基础轮次已完成，继续加一轮还是进入下一块？",
            style = MaterialTheme.typography.bodyMedium,
            color = FitColors.TextSecondary
        )
        Spacer(Modifier.height(FitDimens.GapSm))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton(text = "再加一轮", modifier = Modifier.weight(1f), onClick = onAddRound)
            GhostButton(text = "进下一块", modifier = Modifier.weight(1f), onClick = onFinishBlock)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionSummarySheet(summary: SessionSummaryUi, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FitColors.Black
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FitDimens.ScreenPadding, vertical = 8.dp)
        ) {
            MicroLabel("训练完成", color = FitColors.Signal)
            Spacer(Modifier.height(2.dp))
            Text(
                text = summary.dayTitle,
                style = MaterialTheme.typography.headlineMedium,
                color = FitColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(FitDimens.GapMd))
            Row(horizontalArrangement = Arrangement.spacedBy(FitDimens.GapSm)) {
                StatTile(
                    label = "时长",
                    value = summary.durationMinutes.toString(),
                    modifier = Modifier.weight(1f),
                    unit = "分"
                )
                StatTile(
                    label = "正式组",
                    value = summary.workingSets.toString(),
                    modifier = Modifier.weight(1f),
                    unit = "组"
                )
            }
            Spacer(Modifier.height(FitDimens.GapSm))
            Row(horizontalArrangement = Arrangement.spacedBy(FitDimens.GapSm)) {
                StatTile(
                    label = "总容量",
                    value = formatVolumeValue(summary.totalVolumeKg),
                    modifier = Modifier.weight(1f),
                    unit = volumeUnitLabel(summary.totalVolumeKg),
                    accent = FitColors.Signal
                )
                StatTile(
                    label = "PR 数",
                    value = summary.prs.size.toString(),
                    modifier = Modifier.weight(1f),
                    unit = "项",
                    accent = if (summary.prs.isEmpty()) FitColors.TextPrimary else FitColors.Pr
                )
            }
            if (summary.warmupSets > 0) {
                Spacer(Modifier.height(FitDimens.GapXs))
                MicroLabel("另含 " + summary.warmupSets + " 组热身（不计入容量与 PR）", color = FitColors.TextTertiary)
            }

            if (summary.prs.isNotEmpty()) {
                Spacer(Modifier.height(FitDimens.GapLg))
                SectionHeader(title = "本次新 PR")
                Spacer(Modifier.height(FitDimens.GapXs))
                summary.prs.forEachIndexed { index, hit ->
                    if (index > 0) Spacer(Modifier.height(FitDimens.GapXs))
                    FitCard(
                        background = FitColors.SurfaceHigh,
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "PR",
                                style = MaterialTheme.typography.labelLarge,
                                color = FitColors.Pr
                            )
                            Spacer(Modifier.width(FitDimens.GapSm))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = hit.exerciseName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = FitColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = hit.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = FitColors.Success,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            summary.nextSuggestion?.let { next ->
                Spacer(Modifier.height(FitDimens.GapLg))
                SectionHeader(title = "下一次训练")
                Spacer(Modifier.height(FitDimens.GapXs))
                FitCard(
                    background = FitColors.SurfaceHigh,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FitIcon(FitIcon.CALENDAR, tint = FitColors.Signal, size = 18.dp)
                        Spacer(Modifier.width(FitDimens.GapSm))
                        Text(
                            text = next,
                            style = MaterialTheme.typography.bodyMedium,
                            color = FitColors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(Modifier.height(FitDimens.GapLg))
            SignalButton(text = "收工", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun MessageBar(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(message) {
        delay(2600L)
        onDismiss()
    }
    val shape = RoundedCornerShape(FitDimens.ControlRadius)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp)
            .clip(shape)
            .background(FitColors.SurfaceHigh)
            .clickable { onDismiss() }
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            text = message,
            style = numericStyle(13),
            color = FitColors.TextPrimary
        )
    }
}
