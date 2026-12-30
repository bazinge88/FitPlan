package com.suyi.fit.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.PlanSlot
import com.suyi.fit.ui.components.FitCard
import com.suyi.fit.ui.components.FitTopBar
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.SegmentedControl
import com.suyi.fit.ui.components.StepButton
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens

private val BLOCK_TYPE_OPTIONS = listOf("独立", "超级", "三连")
private val BLOCK_TYPE_VALUES = listOf(BlockType.STRAIGHT, BlockType.SUPERSET, BlockType.TRISET)

/**
 * 完整但克制的计划编辑器：训练日增改排归档、块增删改排与轮间休息、
 * 槽位详情（名称/指标/单双侧/群聚/提示语）与主档复用。
 * 只写模板层，历史快照（logged_sets）永远不受影响。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplateEditSheet(
    day: PlanDay,
    canArchiveDay: Boolean,
    canMoveDayUp: Boolean,
    canMoveDayDown: Boolean,
    allExercises: List<ExerciseMasterEntity>,
    onDismiss: () -> Unit,
    onUpdateDayMeta: (String, String) -> Unit,
    onMoveDay: (Int) -> Unit,
    onArchiveDay: () -> Unit,
    onAddBlock: (BlockType, Int, Int, Int) -> Unit,
    onUpdateBlockConfig: (String, BlockType, Int, Int, Int) -> Unit,
    onMoveBlock: (String, Int) -> Unit,
    onDeleteBlock: (String) -> Unit,
    onSlotWeight: (String, Double?) -> Unit,
    onDeleteSlot: (String) -> Unit,
    onAddSlotFromMaster: (String, String, Double?) -> Unit,
    onAddCustomExercise: (String, String, MetricType, Double?, Laterality) -> Unit,
    onUpdateSlotDetails: (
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
    ) -> Unit
) {
    var addTargetBlock by remember { mutableStateOf<String?>(null) }
    var editingSlot by remember { mutableStateOf<PlanSlot?>(null) }
    var editingDayMeta by remember { mutableStateOf(false) }
    var confirmArchive by remember { mutableStateOf(false) }
    var confirmDeleteBlockId by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FitColors.Black
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FitDimens.ScreenPadding)
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        ) {
            FitTopBar(
                title = day.title,
                actions = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (canMoveDayUp) {
                            SheetTextAction("上移", FitColors.TextSecondary) { onMoveDay(-1) }
                        }
                        if (canMoveDayDown) {
                            SheetTextAction("下移", FitColors.TextSecondary) { onMoveDay(1) }
                        }
                        SheetTextAction("改名", FitColors.Signal) { editingDayMeta = true }
                    }
                }
            )
            if (day.subtitle.isNotBlank()) {
                MicroLabel(text = day.subtitle, color = FitColors.TextSecondary)
            }

            day.blocks.forEachIndexed { blockIdx, block ->
                Spacer(Modifier.height(FitDimens.GapMd))
                FitCard(
                    modifier = Modifier.fillMaxWidth(),
                    background = FitColors.Surface,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    // 块头：编号 + 类型 + 上下移 + 删块
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NumericText(
                            text = block.slots.firstOrNull()?.code ?: "—",
                            size = 14,
                            color = FitColors.Signal
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = block.typeLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = FitColors.TextSecondary
                        )
                        Spacer(Modifier.weight(1f))
                        if (blockIdx > 0) {
                            SheetTextAction("上移", FitColors.TextSecondary) { onMoveBlock(block.id, -1) }
                        }
                        if (blockIdx < day.blocks.lastIndex) {
                            SheetTextAction("下移", FitColors.TextSecondary) { onMoveBlock(block.id, 1) }
                        }
                        SheetTextAction("删块", FitColors.Danger) { confirmDeleteBlockId = block.id }
                    }

                    Spacer(Modifier.height(FitDimens.GapSm))
                    // 类型切换
                    SegmentedControl(
                        options = BLOCK_TYPE_OPTIONS,
                        selectedIndex = BLOCK_TYPE_VALUES.indexOf(block.type).coerceAtLeast(0),
                        onSelect = { index ->
                            val type = BLOCK_TYPE_VALUES.getOrElse(index) { BlockType.STRAIGHT }
                            onUpdateBlockConfig(
                                block.id,
                                type,
                                block.roundsMin,
                                block.roundsMax,
                                block.restAfterRoundSec
                            )
                        }
                    )

                    Spacer(Modifier.height(FitDimens.GapSm))
                    // 轮次调节
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MicroLabel("轮次")
                        Spacer(Modifier.width(8.dp))
                        StepButton("−") {
                            val nextMin = (block.roundsMin - 1).coerceAtLeast(1)
                            val nextMax = if (block.roundsMax > nextMin && block.roundsMax > 1) block.roundsMax - 1 else nextMin
                            onUpdateBlockConfig(block.id, block.type, nextMin, nextMax, block.restAfterRoundSec)
                        }
                        NumericText(
                            text = if (block.roundsMin == block.roundsMax) "${block.roundsMin}轮" else "${block.roundsMin}-${block.roundsMax}轮",
                            size = 12,
                            color = FitColors.TextPrimary,
                            modifier = Modifier.weight(1f),
                            align = TextAlign.Center
                        )
                        StepButton("+") {
                            val nextMax = (block.roundsMax + 1).coerceAtMost(com.suyi.fit.domain.Invariants.MAX_ROUNDS)
                            onUpdateBlockConfig(block.id, block.type, block.roundsMin, nextMax, block.restAfterRoundSec)
                        }
                    }
                    Spacer(Modifier.height(FitDimens.GapXs))
                    // 轮间休息调节
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MicroLabel("轮间休息")
                        Spacer(Modifier.width(8.dp))
                        StepButton("−") {
                            onUpdateBlockConfig(
                                block.id, block.type, block.roundsMin, block.roundsMax,
                                (block.restAfterRoundSec - 15).coerceAtLeast(15)
                            )
                        }
                        NumericText(
                            text = "${block.restAfterRoundSec}s",
                            size = 12,
                            color = FitColors.TextSecondary,
                            modifier = Modifier.weight(1f),
                            align = TextAlign.Center
                        )
                        StepButton("+") {
                            onUpdateBlockConfig(
                                block.id, block.type, block.roundsMin, block.roundsMax,
                                (block.restAfterRoundSec + 15).coerceAtMost(300)
                            )
                        }
                    }

                    if (block.slots.isEmpty()) {
                        Spacer(Modifier.height(FitDimens.GapSm))
                        MicroLabel("空动作块 · 请添加动作或删除该块", color = FitColors.TextSecondary)
                    }

                    block.slots.forEach { slot ->
                        Spacer(Modifier.height(FitDimens.GapXs))
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(FitDimens.SmallRadius))
                                .background(FitColors.SurfaceHigh)
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { editingSlot = slot },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = slot.code + " " + slot.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = FitColors.TextPrimary
                                    )
                                    MicroLabel(
                                        text = slot.targetLabel,
                                        color = FitColors.TextSecondary
                                    )
                                }
                            }
                            Spacer(Modifier.height(FitDimens.GapXs))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StepButton("−") {
                                    val current = slot.targetWeightKg ?: 0.0
                                    onSlotWeight(slot.id, (current - 2.5).coerceAtLeast(Invariants.MIN_WEIGHT_KG))
                                }
                                NumericText(
                                    text = slot.targetWeightKg?.let { trimWeight(it) } ?: "待填",
                                    size = 13,
                                    color = if (slot.targetWeightKg == null) FitColors.TextSecondary else FitColors.Signal,
                                    modifier = Modifier.weight(1f),
                                    align = TextAlign.Center
                                )
                                StepButton("+") {
                                    val current = slot.targetWeightKg ?: 0.0
                                    onSlotWeight(slot.id, (current + 2.5).coerceAtMost(Invariants.MAX_WEIGHT_KG))
                                }
                                Spacer(Modifier.width(4.dp))
                                Box(
                                    modifier = Modifier
                                        .height(FitDimens.TapTarget)
                                        .clip(RoundedCornerShape(FitDimens.SmallRadius))
                                        .clickable { onDeleteSlot(slot.id) }
                                        .padding(horizontal = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "删",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = FitColors.Danger
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(FitDimens.GapSm))
                    GhostButton(
                        text = "＋ 添加动作",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { addTargetBlock = block.id }
                    )
                }
            }

            Spacer(Modifier.height(FitDimens.GapLg))
            Hairline()
            Spacer(Modifier.height(FitDimens.GapMd))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton(
                    text = "＋ 新增动作块",
                    modifier = Modifier.weight(1f),
                    onClick = { onAddBlock(BlockType.STRAIGHT, 3, 3, 90) }
                )
                if (canArchiveDay) {
                    GhostButton(
                        text = "归档此日",
                        modifier = Modifier.width(104.dp),
                        onClick = { confirmArchive = true }
                    )
                }
            }
            Spacer(Modifier.height(FitDimens.GapLg))
        }
    }

    if (editingDayMeta) {
        EditDayMetaDialog(
            initialTitle = day.title,
            initialSubtitle = day.subtitle,
            onDismiss = { editingDayMeta = false },
            onConfirm = { title, subtitle ->
                onUpdateDayMeta(title, subtitle)
                editingDayMeta = false
            }
        )
    }

    if (confirmArchive) {
        AlertDialog(
            onDismissRequest = { confirmArchive = false },
            containerColor = FitColors.Surface,
            shape = RoundedCornerShape(FitDimens.CardRadius),
            title = { Text("归档「${day.title}」？", style = MaterialTheme.typography.titleLarge, color = FitColors.TextPrimary) },
            text = { Text("归档后不再显示在今日训练列表，但历史训练记录与曲线完整保留。", color = FitColors.TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmArchive = false
                    onArchiveDay()
                }) { Text("归档", color = FitColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmArchive = false }) { Text("取消", color = FitColors.TextSecondary) }
            }
        )
    }

    confirmDeleteBlockId?.let { blockId ->
        AlertDialog(
            onDismissRequest = { confirmDeleteBlockId = null },
            containerColor = FitColors.Surface,
            shape = RoundedCornerShape(FitDimens.CardRadius),
            title = { Text("删除该动作块？", style = MaterialTheme.typography.titleLarge, color = FitColors.TextPrimary) },
            text = { Text("仅从模板移除该块及其槽位，不影响历史训练快照。", color = FitColors.TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteBlock(blockId)
                    confirmDeleteBlockId = null
                }) { Text("删除", color = FitColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteBlockId = null }) { Text("取消", color = FitColors.TextSecondary) }
            }
        )
    }

    addTargetBlock?.let { blockId ->
        AddSlotDialog(
            allExercises = allExercises,
            onDismiss = { addTargetBlock = null },
            onReuseMaster = { exerciseId, weight ->
                onAddSlotFromMaster(blockId, exerciseId, weight)
                addTargetBlock = null
            },
            onCreateCustom = { name, metric, weight, laterality ->
                onAddCustomExercise(blockId, name, metric, weight, laterality)
                addTargetBlock = null
            }
        )
    }

    editingSlot?.let { slot ->
        EditSlotDialog(
            slot = slot,
            onDismiss = { editingSlot = null },
            onSave = { name, metric, lat, weight, rMin, rMax, cluster, intra, dMin, dMax, dist, cue, finalCue ->
                onUpdateSlotDetails(
                    slot.id, name, metric, lat, weight, rMin, rMax, cluster, intra, dMin, dMax, dist, cue, finalCue
                )
                editingSlot = null
            }
        )
    }
}

@Composable
private fun EditDayMetaDialog(
    initialTitle: String,
    initialSubtitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var title by remember { mutableStateOf(initialTitle) }
    var subtitle by remember { mutableStateOf(initialSubtitle) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FitColors.Surface,
        shape = RoundedCornerShape(FitDimens.CardRadius),
        title = { Text("编辑训练日", style = MaterialTheme.typography.titleLarge, color = FitColors.TextPrimary) },
        text = {
            Column {
                FitInputField(
                    value = title,
                    onValueChange = { title = it.take(40) },
                    label = "标题"
                )
                Spacer(Modifier.height(FitDimens.GapSm))
                FitInputField(
                    value = subtitle,
                    onValueChange = { subtitle = it.take(60) },
                    label = "副标题"
                )
            }
        },
        confirmButton = {
            TextButton(enabled = title.isNotBlank(), onClick = { onConfirm(title.trim(), subtitle.trim()) }) {
                Text("保存", color = FitColors.Signal)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = FitColors.TextSecondary) }
        }
    )
}

@Composable
private fun AddSlotDialog(
    allExercises: List<ExerciseMasterEntity>,
    onDismiss: () -> Unit,
    onReuseMaster: (String, Double?) -> Unit,
    onCreateCustom: (String, MetricType, Double?, Laterality) -> Unit
) {
    var reuseMode by remember { mutableStateOf(allExercises.isNotEmpty()) }
    var search by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var metric by remember { mutableStateOf(MetricType.WEIGHT_REPS) }
    var laterality by remember { mutableStateOf(Laterality.BILATERAL) }
    var weight by remember { mutableStateOf(10.0) }

    val filtered = remember(allExercises, search) {
        val q = search.trim()
        if (q.isEmpty()) allExercises else allExercises.filter { it.name.contains(q, ignoreCase = true) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FitColors.Surface,
        shape = RoundedCornerShape(FitDimens.CardRadius),
        title = { Text("添加动作", style = MaterialTheme.typography.titleLarge, color = FitColors.TextPrimary) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OptionChip("复用主档", reuseMode) { reuseMode = true }
                    OptionChip("新建动作", !reuseMode) { reuseMode = false }
                }
                Spacer(Modifier.height(FitDimens.GapMd))
                if (reuseMode) {
                    FitInputField(
                        value = search,
                        onValueChange = { search = it.take(24) },
                        label = "检索动作库"
                    )
                    Spacer(Modifier.height(FitDimens.GapSm))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .clip(RoundedCornerShape(FitDimens.SmallRadius))
                            .background(FitColors.SurfaceHigh)
                            .verticalScroll(rememberScrollState())
                    ) {
                        filtered.forEachIndexed { index, ex ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onReuseMaster(ex.id, ex.latestWeightKg) }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = ex.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = FitColors.TextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = ex.latestWeightKg?.let { trimWeight(it) + "kg" } ?: "复用",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = FitColors.Signal
                                )
                            }
                            if (index < filtered.lastIndex) Hairline()
                        }
                        if (filtered.isEmpty()) {
                            MicroLabel(
                                text = "无匹配动作，可切换到「新建动作」",
                                color = FitColors.TextSecondary,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                } else {
                    FitInputField(
                        value = name,
                        onValueChange = { name = it.take(40) },
                        label = "动作名称"
                    )
                    Spacer(Modifier.height(FitDimens.GapSm))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OptionChip("重量×次数", metric == MetricType.WEIGHT_REPS) { metric = MetricType.WEIGHT_REPS }
                        OptionChip("等长秒", metric == MetricType.ISOMETRIC_SEC) { metric = MetricType.ISOMETRIC_SEC }
                        OptionChip("距离米", metric == MetricType.DISTANCE_M) { metric = MetricType.DISTANCE_M }
                    }
                    Spacer(Modifier.height(FitDimens.GapSm))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OptionChip("双侧", laterality == Laterality.BILATERAL) { laterality = Laterality.BILATERAL }
                        OptionChip("单侧(容量×2)", laterality == Laterality.UNILATERAL) { laterality = Laterality.UNILATERAL }
                    }
                    Spacer(Modifier.height(FitDimens.GapMd))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MicroLabel("目标负重 kg")
                        Spacer(Modifier.weight(1f))
                        StepButton("−") { weight = (weight - 2.5).coerceAtLeast(Invariants.MIN_WEIGHT_KG) }
                        NumericText(
                            text = trimWeight(weight),
                            size = 14,
                            modifier = Modifier.width(56.dp),
                            align = TextAlign.Center
                        )
                        StepButton("+") { weight = (weight + 2.5).coerceAtMost(Invariants.MAX_WEIGHT_KG) }
                    }
                }
            }
        },
        confirmButton = {
            if (!reuseMode) {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = { onCreateCustom(name.trim(), metric, weight, laterality) }
                ) { Text("加入", color = FitColors.Signal) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = FitColors.TextSecondary) }
        }
    )
}

@Composable
private fun EditSlotDialog(
    slot: PlanSlot,
    onDismiss: () -> Unit,
    onSave: (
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
    ) -> Unit
) {
    var name by remember(slot.id) { mutableStateOf(slot.name) }
    var metric by remember(slot.id) { mutableStateOf(slot.metric) }
    var laterality by remember(slot.id) { mutableStateOf(slot.laterality) }
    var weightText by remember(slot.id) { mutableStateOf(slot.targetWeightKg?.let(::trimWeight) ?: "") }
    var repsMinText by remember(slot.id) { mutableStateOf(slot.repsMin?.toString() ?: "") }
    var repsMaxText by remember(slot.id) { mutableStateOf(slot.repsMax?.toString() ?: "") }
    var clusterText by remember(slot.id) { mutableStateOf(slot.clusterPattern ?: "") }
    var intraSec by remember(slot.id) { mutableIntStateOf(slot.intraRestSec ?: 15) }
    var durMinText by remember(slot.id) { mutableStateOf(slot.durationMin?.toString() ?: "") }
    var durMaxText by remember(slot.id) { mutableStateOf(slot.durationMax?.toString() ?: "") }
    var distText by remember(slot.id) { mutableStateOf(slot.distanceMeters?.let(::trimWeight) ?: "") }
    var cueText by remember(slot.id) { mutableStateOf(slot.cueText ?: "") }
    var finalCueText by remember(slot.id) { mutableStateOf(slot.finalCueText ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FitColors.Surface,
        shape = RoundedCornerShape(FitDimens.CardRadius),
        title = { Text("槽位详情 · ${slot.code}", style = MaterialTheme.typography.titleLarge, color = FitColors.TextPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FitInputField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = "动作名称"
                )
                Spacer(Modifier.height(FitDimens.GapSm))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OptionChip("重量×次数", metric == MetricType.WEIGHT_REPS) { metric = MetricType.WEIGHT_REPS }
                    OptionChip("等长秒", metric == MetricType.ISOMETRIC_SEC) { metric = MetricType.ISOMETRIC_SEC }
                    OptionChip("距离米", metric == MetricType.DISTANCE_M) { metric = MetricType.DISTANCE_M }
                }
                Spacer(Modifier.height(FitDimens.GapSm))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OptionChip("双侧", laterality == Laterality.BILATERAL) { laterality = Laterality.BILATERAL }
                    OptionChip("单侧", laterality == Laterality.UNILATERAL) { laterality = Laterality.UNILATERAL }
                }
                Spacer(Modifier.height(FitDimens.GapSm))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FitInputField(
                        value = weightText,
                        onValueChange = { weightText = Invariants.sanitizeSignedDecimal(it) },
                        label = "目标负重 kg（留空=待填）",
                        keyboardType = KeyboardType.Decimal,
                        modifier = Modifier.weight(1f)
                    )
                    StepButton("±") {
                        weightText = Invariants.toggleWeightSign(weightText)
                    }
                }
                Spacer(Modifier.height(FitDimens.GapSm))
                when (metric) {
                    MetricType.WEIGHT_REPS -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FitInputField(
                                value = repsMinText,
                                onValueChange = { repsMinText = it.filter(Char::isDigit).take(3) },
                                label = "最少次数",
                                modifier = Modifier.weight(1f)
                            )
                            FitInputField(
                                value = repsMaxText,
                                onValueChange = { repsMaxText = it.filter(Char::isDigit).take(3) },
                                label = "最多次数",
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.height(FitDimens.GapSm))
                        FitInputField(
                            value = clusterText,
                            onValueChange = { clusterText = it.take(12) },
                            label = "群聚模式（如 4+4 或 5+3，留空为普通组）"
                        )
                        if (clusterText.contains('+')) {
                            Spacer(Modifier.height(FitDimens.GapXs))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                MicroLabel("段间微间歇")
                                Spacer(Modifier.weight(1f))
                                StepButton("−5") { intraSec = (intraSec - 5).coerceAtLeast(5) }
                                NumericText(
                                    text = "${intraSec}s",
                                    size = 14,
                                    modifier = Modifier.width(48.dp),
                                    align = TextAlign.Center
                                )
                                StepButton("+5") { intraSec = (intraSec + 5).coerceAtMost(90) }
                            }
                        }
                    }
                    MetricType.ISOMETRIC_SEC -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FitInputField(
                                value = durMinText,
                                onValueChange = { durMinText = it.filter(Char::isDigit).take(4) },
                                label = "目标秒数(下限)",
                                modifier = Modifier.weight(1f)
                            )
                            FitInputField(
                                value = durMaxText,
                                onValueChange = { durMaxText = it.filter(Char::isDigit).take(4) },
                                label = "目标秒数(上限)",
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    MetricType.DISTANCE_M -> {
                        FitInputField(
                            value = distText,
                            onValueChange = { distText = it.take(6) },
                            label = "目标距离 米"
                        )
                    }
                }
                Spacer(Modifier.height(FitDimens.GapSm))
                FitInputField(
                    value = cueText,
                    onValueChange = { cueText = it.take(120) },
                    label = "动作提示语（可选）"
                )
                Spacer(Modifier.height(FitDimens.GapSm))
                FitInputField(
                    value = finalCueText,
                    onValueChange = { finalCueText = it.take(120) },
                    label = "末轮脉冲提示语（可选）"
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    onSave(
                        name.trim(),
                        metric,
                        laterality,
                        weightText.toDoubleOrNull(),
                        repsMinText.toIntOrNull(),
                        repsMaxText.toIntOrNull(),
                        clusterText.trim().ifBlank { null },
                        intraSec,
                        durMinText.toIntOrNull(),
                        durMaxText.toIntOrNull(),
                        distText.toDoubleOrNull(),
                        cueText.trim().ifBlank { null },
                        finalCueText.trim().ifBlank { null }
                    )
                }
            ) { Text("保存", color = FitColors.Signal) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = FitColors.TextSecondary) }
        }
    )
}

@Composable
private fun SheetTextAction(label: String, color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(FitDimens.TapTarget)
            .clip(RoundedCornerShape(FitDimens.SmallRadius))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = label, style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1)
    }
}

@Composable
private fun OptionChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(40.dp)
            .clip(RoundedCornerShape(FitDimens.SmallRadius))
            .background(if (active) FitColors.Signal.copy(alpha = 0.16f) else FitColors.SurfaceHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) FitColors.Signal else FitColors.TextSecondary,
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FitInputField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        label = { Text(label) },
        shape = RoundedCornerShape(FitDimens.SmallRadius),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = FitColors.TextPrimary,
            unfocusedTextColor = FitColors.TextPrimary,
            focusedContainerColor = FitColors.SurfaceHigh,
            unfocusedContainerColor = FitColors.SurfaceHigh,
            cursorColor = FitColors.Signal,
            focusedBorderColor = FitColors.Signal,
            unfocusedBorderColor = FitColors.Hairline,
            focusedLabelColor = FitColors.Signal,
            unfocusedLabelColor = FitColors.TextSecondary
        )
    )
}

private fun trimWeight(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
