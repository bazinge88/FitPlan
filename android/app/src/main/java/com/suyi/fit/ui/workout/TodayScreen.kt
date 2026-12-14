package com.suyi.fit.ui.workout

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suyi.fit.data.LoggedReceipt
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.PlanSlot
import com.suyi.fit.domain.WeightRecommendation
import com.suyi.fit.domain.fsm.ExecutionState
import com.suyi.fit.platform.Haptics
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.SignalButton
import com.suyi.fit.ui.components.StatusPill
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.numericStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
fun TodayScreen(vm: WorkoutViewModel, haptics: Haptics) {
    val ui by vm.state.collectAsStateWithLifecycle()
    var editingDayId by remember { mutableStateOf<String?>(null) }
    var endDialogOpen by remember { mutableStateOf(false) }
    var addDayDialogOpen by remember { mutableStateOf(false) }
    var importModeDialogOpen by remember { mutableStateOf(false) }
    var pendingOverwriteTemplates by remember { mutableStateOf(true) }

    val view = LocalView.current
    val keepOnActive = ui.keepScreenOn && ui.execution != null
    DisposableEffect(view, keepOnActive) {
        view.keepScreenOn = keepOnActive
        onDispose { view.keepScreenOn = false }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.importFrom(it, pendingOverwriteTemplates) }
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri?.let(vm::exportTo)
    }

    Box(Modifier.fillMaxSize().background(FitColors.Black)) {
        when {
            ui.loading -> LoadingPane()

            ui.execution == null -> PlanPicker(
                days = ui.days,
                onStart = vm::startDay,
                onEdit = { editingDayId = it },
                onAddDay = { addDayDialogOpen = true },
                onImport = { importModeDialogOpen = true },
                onExport = { exportLauncher.launch("fit-backup-" + System.currentTimeMillis() + ".json") }
            )

            else -> ExecutionPane(
                state = ui.execution!!,
                resumeBanner = ui.resumeBanner,
                keepScreenOn = ui.keepScreenOn,
                undoReceipt = ui.undoReceipt,
                lastHint = ui.lastHint,
                weightRecommendation = ui.weightRecommendation,
                isoTimer = ui.isoTimer,
                clock = vm.clock,
                onToggleKeepScreenOn = vm::toggleKeepScreenOn,
                onPause = vm::pauseSession,
                onResume = vm::resumeSession,
                onRequestEnd = { endDialogOpen = true },
                onComplete = vm::completeSet,
                onUndo = vm::undoLastSet,
                onToggleIso = { ui.execution?.currentSlot?.id?.let(vm::toggleIsoTimer) },
                onResetIso = { ui.execution?.currentSlot?.id?.let(vm::resetIsoTimer) },
                onAdjustIso = { delta -> ui.execution?.currentSlot?.id?.let { vm.adjustIsoSeconds(it, delta) } },
                onSetIso = { sec -> ui.execution?.currentSlot?.id?.let { vm.setIsoSeconds(it, sec) } },
                onIsoTargetReached = { ui.execution?.currentSlot?.id?.let(vm::onIsoTargetReached) },
                onAdjustRest = vm::adjustRest,
                onSkipRest = vm::skipRest,
                onRestElapsed = vm::onRestElapsed,
                onAddRound = vm::addExtraRound,
                onFinishBlock = vm::finishBlockNow,
                onPeek = vm::openPeek,
                onSwitch = vm::openSwitchSheet
            )
        }

        ui.message?.let { message ->
            MessageBar(message = message, onDismiss = vm::consumeMessage, modifier = Modifier.align(Alignment.BottomCenter))
        }
    }

    if (endDialogOpen && ui.execution != null) {
        val logged = ui.execution!!.totalSetsLogged
        AlertDialog(
            onDismissRequest = { endDialogOpen = false },
            containerColor = FitColors.SurfaceHigh,
            title = { Text("结束本次训练？", color = FitColors.TextPrimary) },
            text = {
                Text(
                    text = if (logged > 0) "已完成 $logged 组正式训练。可保存为完赛战报，或直接放弃。" else "尚未记录正式组，确认放弃本次训练？",
                    color = FitColors.TextSecondary
                )
            },
            confirmButton = {
                if (logged > 0) {
                    TextButton(onClick = {
                        endDialogOpen = false
                        vm.finishSessionManually()
                    }) { Text("保存战报", color = FitColors.Signal) }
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
                        }) { Text("放弃", color = FitColors.Danger) }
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

    if (ui.switchSheetOpen && ui.execution != null) {
        SwitchBlockSheet(
            days = ui.days,
            currentDayId = ui.execution!!.dayId,
            currentBlockId = ui.execution!!.currentBlock?.id,
            progress = ui.execution!!.progress,
            onJumpBlock = vm::jumpToBlock,
            onSwitchDay = vm::switchDay,
            onDismiss = vm::closeSwitchSheet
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

    if (importModeDialogOpen) {
        AlertDialog(
            onDismissRequest = { importModeDialogOpen = false },
            containerColor = FitColors.SurfaceHigh,
            title = { Text("导入备份策略", color = FitColors.TextPrimary) },
            text = {
                Text(
                    text = "v1 / v2 JSON 备份均自动识别。导入 v2 备份时请选择模板处理方式（历史训练记录始终去重合并）：",
                    color = FitColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingOverwriteTemplates = true
                    importModeDialogOpen = false
                    importLauncher.launch(arrayOf("application/json", "text/plain"))
                }) { Text("覆盖恢复模板", color = FitColors.Signal) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        pendingOverwriteTemplates = false
                        importModeDialogOpen = false
                        importLauncher.launch(arrayOf("application/json", "text/plain"))
                    }) { Text("仅合并记录", color = FitColors.TextPrimary) }
                    TextButton(onClick = { importModeDialogOpen = false }) {
                        Text("取消", color = FitColors.TextSecondary)
                    }
                }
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
private fun PlanPicker(
    days: List<PlanDay>,
    onStart: (String) -> Unit,
    onEdit: (String) -> Unit,
    onAddDay: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Text(
            text = "今日训练",
            style = androidx.compose.material3.MaterialTheme.typography.displayLarge,
            color = FitColors.TextPrimary
        )
        Spacer(Modifier.height(6.dp))
        MicroLabel("选一天，直接开练。零登录、零网络。")
        Spacer(Modifier.height(24.dp))

        if (days.isEmpty()) {
            MicroLabel("正在注入 4 天计划…", color = FitColors.TextSecondary)
        }

        days.forEach { day ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(FitColors.Surface, RoundedCornerShape(2.dp))
                    .clickable { onStart(day.id) }
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NumericText(text = "D" + day.sortOrder, size = 13, color = FitColors.Signal)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = day.title,
                        style = androidx.compose.material3.MaterialTheme.typography.headlineMedium,
                        color = FitColors.TextPrimary
                    )
                    MicroLabel("编辑", color = FitColors.Signal, modifier = Modifier
                        .clickable { onEdit(day.id) }
                        .padding(horizontal = 8.dp, vertical = 4.dp))
                    Spacer(Modifier.width(4.dp))
                    MicroLabel(day.totalBlocks.toString() + " 块 · " + day.totalSlots + " 动作")
                }
                Spacer(Modifier.height(4.dp))
                MicroLabel(day.subtitle, color = FitColors.TextSecondary)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    day.blocks.forEach { block ->
                        StatusPill(
                            text = block.typeLabel + " " + block.slots.size,
                            color = FitColors.TextSecondary
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        Spacer(Modifier.height(4.dp))
        GhostButton(text = "＋ 新增训练日", modifier = Modifier.fillMaxWidth(), onClick = onAddDay)

        Spacer(Modifier.height(20.dp))
        Hairline()
        Spacer(Modifier.height(16.dp))
        MicroLabel("数据备份（离线）", color = FitColors.TextSecondary)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton(text = "导入备份", modifier = Modifier.weight(1f), onClick = onImport)
            GhostButton(text = "导出全量备份", modifier = Modifier.weight(1f), onClick = onExport)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ExecutionPane(
    state: ExecutionState,
    resumeBanner: Boolean,
    keepScreenOn: Boolean,
    undoReceipt: LoggedReceipt?,
    lastHint: String?,
    weightRecommendation: WeightRecommendation?,
    isoTimer: IsometricTimerState,
    clock: com.suyi.fit.platform.MonotonicClock,
    onToggleKeepScreenOn: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRequestEnd: () -> Unit,
    onComplete: (Double?, Int?, Int?, Double?, Boolean) -> Unit,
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
    onPeek: (String) -> Unit,
    onSwitch: () -> Unit
) {
    val block = state.currentBlock
    val slot = state.currentSlot

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                MicroLabel(state.dayTitle, color = FitColors.Signal)
                NumericText(
                    text = state.totalSetsLogged.toString() + " / " + state.setsPlanned + " 组",
                    size = 13,
                    color = FitColors.TextSecondary
                )
            }
            Box(
                modifier = Modifier
                    .height(48.dp)
                    .border(
                        1.dp,
                        if (keepScreenOn) FitColors.Signal else FitColors.Hairline,
                        RoundedCornerShape(2.dp)
                    )
                    .clickable(onClick = onToggleKeepScreenOn)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                MicroLabel(
                    text = if (keepScreenOn) "常亮 ✓" else "常亮",
                    color = if (keepScreenOn) FitColors.Signal else FitColors.TextSecondary
                )
            }
            Spacer(Modifier.width(6.dp))
            if (state.status == com.suyi.fit.domain.SessionStatus.PAUSED) {
                GhostButton(text = "继续", modifier = Modifier.width(64.dp), onClick = onResume)
            } else {
                GhostButton(text = "挂起", modifier = Modifier.width(64.dp), onClick = onPause)
            }
            Spacer(Modifier.width(6.dp))
            GhostButton(text = "结束", modifier = Modifier.width(60.dp), onClick = onRequestEnd)
        }

        Spacer(Modifier.height(12.dp))

        if (resumeBanner || state.status == com.suyi.fit.domain.SessionStatus.PAUSED) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .border(1.dp, FitColors.Signal, RoundedCornerShape(2.dp))
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    MicroLabel(
                        if (state.status == com.suyi.fit.domain.SessionStatus.PAUSED) "训练已暂停" else "上次训练未完成",
                        color = FitColors.Signal
                    )
                    MicroLabel("游标已恢复，点继续接着练", color = FitColors.TextSecondary)
                }
                GhostButton(text = "继续", modifier = Modifier.width(80.dp), onClick = onResume)
            }
            Spacer(Modifier.height(12.dp))
        }

        if (block != null) {
            BlockCard(block = block, state = state)
        }

        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.BottomCenter
        ) {
            state.rest?.let { rest ->
                RestBar(
                    rest = rest,
                    clock = clock,
                    onAdjust = onAdjustRest,
                    onSkip = onSkipRest,
                    onElapsed = onRestElapsed,
                )
            }
        }

        if (undoReceipt != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(FitColors.Surface, RoundedCornerShape(2.dp))
                    .border(1.dp, FitColors.Hairline, RoundedCornerShape(2.dp))
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MicroLabel(
                    text = "已记 " + undoReceipt.summary,
                    color = FitColors.TextSecondary,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .clickable(onClick = onUndo)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    MicroLabel("撤销", color = FitColors.Signal)
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        if (state.pendingOptionalRound) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GhostButton(text = "再加一轮", modifier = Modifier.weight(1f), onClick = onAddRound)
                GhostButton(text = "完成本组进下一块", modifier = Modifier.weight(1f), onClick = onFinishBlock)
            }
            Spacer(Modifier.height(8.dp))
        }

        if (slot != null && block != null) {
            SetLoggerPanel(
                slot = slot,
                block = block,
                execution = state,
                clock = clock,
                isoTimer = isoTimer,
                lastHint = lastHint,
                weightRecommendation = weightRecommendation,
                onToggleIso = onToggleIso,
                onResetIso = onResetIso,
                onAdjustIso = onAdjustIso,
                onSetIso = onSetIso,
                onIsoTargetReached = onIsoTargetReached,
                onComplete = onComplete,
                onPeek = { onPeek(slot.exerciseId) }
            )
        }

        Spacer(Modifier.height(8.dp))
        GhostButton(
            text = "切换组合",
            modifier = Modifier.fillMaxWidth(),
            onClick = onSwitch
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun BlockCard(block: PlanBlock, state: ExecutionState) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(FitColors.Surface, RoundedCornerShape(2.dp))
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusPill(text = block.typeLabel, color = FitColors.Signal)
            Spacer(Modifier.width(8.dp))
            MicroLabel(
                text = "第 " + (state.roundIndex + 1) + " / " + block.roundsMax + " 轮",
                color = FitColors.TextSecondary
            )
            if (block.roundsMax > block.roundsMin) {
                Spacer(Modifier.width(6.dp))
                MicroLabel("（" + block.roundsMin + "-" + block.roundsMax + " 轮）", color = FitColors.TextSecondary)
            }
            Spacer(Modifier.weight(1f))
            MicroLabel("已 " + (state.progress[block.id]?.setsLogged ?: 0) + " 组")
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            block.slots.forEachIndexed { index, slot ->
                SlotChip(slot = slot, active = index == state.slotIndex)
            }
        }
        if (state.currentSlot?.let { it.cueText != null } == true) {
            Spacer(Modifier.height(10.dp))
            MicroLabel(state.currentSlot?.cueText ?: "", color = FitColors.TextSecondary)
        }
    }
}

@Composable
private fun SlotChip(slot: PlanSlot, active: Boolean) {
    Column(
        Modifier
            .border(1.dp, if (active) FitColors.Signal else FitColors.Hairline, RoundedCornerShape(2.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        NumericText(
            text = slot.code,
            size = 12,
            color = if (active) FitColors.Signal else FitColors.TextSecondary
        )
        if (slot.isCluster) {
            MicroLabel(slot.clusterPattern ?: "", color = FitColors.Success)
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
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            MicroLabel("训练完成", color = FitColors.Signal)
            Spacer(Modifier.height(4.dp))
            Text(
                text = summary.dayTitle,
                style = androidx.compose.material3.MaterialTheme.typography.headlineMedium,
                color = FitColors.TextPrimary
            )
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SummaryStatCard("时长", summary.durationMinutes.toString() + " 分", Modifier.weight(1f))
                SummaryStatCard(
                    "正式组",
                    summary.workingSets.toString() + if (summary.warmupSets > 0) " (+" + summary.warmupSets + ")" else "",
                    Modifier.weight(1f)
                )
                SummaryStatCard("总容量", summary.totalVolumeKg.roundToInt().toString() + " kg", Modifier.weight(1f))
            }

            if (summary.prs.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Hairline()
                Spacer(Modifier.height(12.dp))
                MicroLabel("本次新 PR", color = FitColors.Signal)
                Spacer(Modifier.height(8.dp))
                summary.prs.forEach { hit ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill("PR", FitColors.Signal)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = hit.exerciseName,
                            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                            color = FitColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        NumericText(text = hit.detail, size = 13, color = FitColors.Success)
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            SignalButton(text = "收工", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SummaryStatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(FitColors.Surface, RoundedCornerShape(2.dp))
            .padding(12.dp)
    ) {
        MicroLabel(label, color = FitColors.TextSecondary)
        Spacer(Modifier.height(4.dp))
        NumericText(text = value, size = 18, color = FitColors.TextPrimary)
    }
}

@Composable
private fun MessageBar(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(message) {
        delay(2600L)
        onDismiss()
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp)
            .background(FitColors.SurfaceHigh, RoundedCornerShape(2.dp))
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
