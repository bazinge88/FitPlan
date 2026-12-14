package com.suyi.fit.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.suyi.fit.data.entity.ExerciseMasterEntity
import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.PlanSlot
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.StepButton
import com.suyi.fit.ui.theme.FitColors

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
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "编辑 · " + day.title,
                        style = androidx.compose.material3.MaterialTheme.typography.headlineMedium,
                        color = FitColors.TextPrimary
                    )
                    MicroLabel(
                        text = day.subtitle.ifBlank { "只改模板，历史记录不受影响" },
                        color = FitColors.TextSecondary
                    )
                }
                MicroLabel(
                    text = "改名",
                    color = FitColors.Signal,
                    modifier = Modifier
                        .clickable { editingDayMeta = true }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
                if (canMoveDayUp) {
                    MicroLabel(
                        text = "↑",
                        color = FitColors.TextSecondary,
                        modifier = Modifier
                            .clickable { onMoveDay(-1) }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
                if (canMoveDayDown) {
                    MicroLabel(
                        text = "↓",
                        color = FitColors.TextSecondary,
                        modifier = Modifier
                            .clickable { onMoveDay(1) }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }

            day.blocks.forEachIndexed { blockIdx, block ->
                Spacer(Modifier.height(16.dp))
                Hairline()
                Spacer(Modifier.height(10.dp))

                // 块头：编号 + 类型切换 + 上下移 + 删块
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NumericText(text = block.slots.firstOrNull()?.code ?: "—", size = 13, color = FitColors.Signal)
                    Spacer(Modifier.width(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            BlockType.STRAIGHT to "独立",
                            BlockType.SUPERSET to "超级",
                            BlockType.TRISET to "三连"
                        ).forEach { (type, label) ->
                            val active = block.type == type
                            Box(
                                Modifier
                                    .border(
                                        1.dp,
                                        if (active) FitColors.Signal else FitColors.Hairline,
                                        RoundedCornerShape(2.dp)
                                    )
                                    .clickable {
                                        onUpdateBlockConfig(
                                            block.id,
                                            type,
                                            block.roundsMin,
                                            block.roundsMax,
                                            block.restAfterRoundSec
                                        )
                                    }
                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                            ) {
                                MicroLabel(label, color = if (active) FitColors.Signal else FitColors.TextSecondary)
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (blockIdx > 0) {
                        MicroLabel("↑", color = FitColors.TextSecondary, modifier = Modifier
                            .clickable { onMoveBlock(block.id, -1) }
                            .padding(horizontal = 6.dp, vertical = 4.dp))
                    }
                    if (blockIdx < day.blocks.lastIndex) {
                        MicroLabel("↓", color = FitColors.TextSecondary, modifier = Modifier
                            .clickable { onMoveBlock(block.id, 1) }
                            .padding(horizontal = 6.dp, vertical = 4.dp))
                    }
                    MicroLabel("删块", color = FitColors.Danger, modifier = Modifier
                        .clickable { confirmDeleteBlockId = block.id }
                        .padding(start = 6.dp, top = 4.dp, bottom = 4.dp))
                }

                Spacer(Modifier.height(8.dp))

                // 轮次与轮间休息调节
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MicroLabel("轮次")
                    Spacer(Modifier.width(6.dp))
                    StepButton("−") {
                        val nextMin = (block.roundsMin - 1).coerceAtLeast(1)
                        val nextMax = if (block.roundsMax > nextMin && block.roundsMax > 1) block.roundsMax - 1 else nextMin
                        onUpdateBlockConfig(block.id, block.type, nextMin, nextMax, block.restAfterRoundSec)
                    }
                    Spacer(Modifier.width(4.dp))
                    NumericText(
                        text = if (block.roundsMin == block.roundsMax) "${block.roundsMin}轮" else "${block.roundsMin}-${block.roundsMax}轮",
                        size = 12,
                        color = FitColors.TextPrimary,
                        modifier = Modifier.width(46.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    StepButton("+") {
                        val nextMax = (block.roundsMax + 1).coerceAtMost(8)
                        onUpdateBlockConfig(block.id, block.type, block.roundsMin, nextMax, block.restAfterRoundSec)
                    }
                    Spacer(Modifier.weight(1f))
                    MicroLabel("休息")
                    Spacer(Modifier.width(6.dp))
                    StepButton("−") {
                        onUpdateBlockConfig(
                            block.id, block.type, block.roundsMin, block.roundsMax,
                            (block.restAfterRoundSec - 15).coerceAtLeast(15)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    NumericText(
                        text = "${block.restAfterRoundSec}s",
                        size = 12,
                        color = FitColors.TextSecondary,
                        modifier = Modifier.width(36.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    StepButton("+") {
                        onUpdateBlockConfig(
                            block.id, block.type, block.roundsMin, block.roundsMax,
                            (block.restAfterRoundSec + 15).coerceAtMost(300)
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                if (block.slots.isEmpty()) {
                    MicroLabel("空动作块 · 请添加动作或删除该块", color = FitColors.TextSecondary)
                }

                block.slots.forEach { slot ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            Modifier
                                .weight(1f)
                                .clickable { editingSlot = slot }
                        ) {
                            Text(
                                text = slot.code + " " + slot.name,
                                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                                color = FitColors.TextPrimary
                            )
                            MicroLabel(slot.targetLabel + " · 点此改详情", color = FitColors.TextSecondary)
                        }
                        StepButton("−") {
                            val current = slot.targetWeightKg ?: 0.0
                            onSlotWeight(slot.id, (current - 2.5).coerceAtLeast(0.0))
                        }
                        Spacer(Modifier.width(4.dp))
                        NumericText(
                            text = slot.targetWeightKg?.let { trimWeight(it) } ?: "待填",
                            size = 13,
                            color = if (slot.targetWeightKg == null) FitColors.TextSecondary else FitColors.Signal,
                            modifier = Modifier.width(40.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        StepButton("+") {
                            val current = slot.targetWeightKg ?: 0.0
                            onSlotWeight(slot.id, (current + 2.5).coerceAtMost(1000.0))
                        }
                        Spacer(Modifier.width(6.dp))
                        MicroLabel("删", color = FitColors.Danger, modifier = Modifier
                            .clickable { onDeleteSlot(slot.id) }
                            .padding(horizontal = 6.dp, vertical = 8.dp))
                    }
                }

                Spacer(Modifier.height(6.dp))
                GhostButton(
                    text = "＋ 添加动作",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { addTargetBlock = block.id }
                )
            }

            Spacer(Modifier.height(18.dp))
            Hairline()
            Spacer(Modifier.height(14.dp))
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
            Spacer(Modifier.height(28.dp))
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
            containerColor = FitColors.SurfaceHigh,
            title = { Text("归档「${day.title}」？", color = FitColors.TextPrimary) },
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
            containerColor = FitColors.SurfaceHigh,
            title = { Text("删除该动作块？", color = FitColors.TextPrimary) },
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
        containerColor = FitColors.SurfaceHigh,
        title = { Text("编辑训练日", color = FitColors.TextPrimary) },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(40) },
                    singleLine = true,
                    label = { Text("标题") }
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = subtitle,
                    onValueChange = { subtitle = it.take(60) },
                    singleLine = true,
                    label = { Text("副标题") }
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
        containerColor = FitColors.SurfaceHigh,
        title = { Text("添加动作", color = FitColors.TextPrimary) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OptionChip("复用主档", reuseMode) { reuseMode = true }
                    OptionChip("新建动作", !reuseMode) { reuseMode = false }
                }
                Spacer(Modifier.height(12.dp))
                if (reuseMode) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it.take(24) },
                        singleLine = true,
                        label = { Text("检索动作库（不分裂曲线）") }
                    )
                    Spacer(Modifier.height(8.dp))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        filtered.forEach { ex ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onReuseMaster(ex.id, ex.latestWeightKg) }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(ex.name, color = FitColors.TextPrimary, modifier = Modifier.weight(1f))
                                MicroLabel(
                                    text = ex.latestWeightKg?.let { trimWeight(it) + "kg" } ?: "复用",
                                    color = FitColors.Signal
                                )
                            }
                            Hairline()
                        }
                        if (filtered.isEmpty()) {
                            MicroLabel("无匹配动作，可切换到「新建动作」")
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(40) },
                        singleLine = true,
                        label = { Text("动作名称") }
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OptionChip("重量×次数", metric == MetricType.WEIGHT_REPS) { metric = MetricType.WEIGHT_REPS }
                        OptionChip("等长秒", metric == MetricType.ISOMETRIC_SEC) { metric = MetricType.ISOMETRIC_SEC }
                        OptionChip("距离米", metric == MetricType.DISTANCE_M) { metric = MetricType.DISTANCE_M }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OptionChip("双侧", laterality == Laterality.BILATERAL) { laterality = Laterality.BILATERAL }
                        OptionChip("单侧(容量×2)", laterality == Laterality.UNILATERAL) { laterality = Laterality.UNILATERAL }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MicroLabel("目标负重 kg")
                        Spacer(Modifier.weight(1f))
                        StepButton("−") { weight = (weight - 2.5).coerceAtLeast(0.0) }
                        Spacer(Modifier.width(8.dp))
                        NumericText(text = trimWeight(weight), size = 14)
                        Spacer(Modifier.width(8.dp))
                        StepButton("+") { weight = (weight + 2.5).coerceAtMost(1000.0) }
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
        containerColor = FitColors.SurfaceHigh,
        title = { Text("槽位详情 · ${slot.code}", color = FitColors.TextPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    singleLine = true,
                    label = { Text("动作名称") }
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OptionChip("重量×次数", metric == MetricType.WEIGHT_REPS) { metric = MetricType.WEIGHT_REPS }
                    OptionChip("等长秒", metric == MetricType.ISOMETRIC_SEC) { metric = MetricType.ISOMETRIC_SEC }
                    OptionChip("距离米", metric == MetricType.DISTANCE_M) { metric = MetricType.DISTANCE_M }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OptionChip("双侧", laterality == Laterality.BILATERAL) { laterality = Laterality.BILATERAL }
                    OptionChip("单侧", laterality == Laterality.UNILATERAL) { laterality = Laterality.UNILATERAL }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = weightText,
                    onValueChange = { weightText = it.take(6) },
                    singleLine = true,
                    label = { Text("目标负重 kg（留空=待填）") }
                )
                Spacer(Modifier.height(8.dp))
                when (metric) {
                    MetricType.WEIGHT_REPS -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = repsMinText,
                                onValueChange = { repsMinText = it.filter(Char::isDigit).take(3) },
                                singleLine = true,
                                label = { Text("最少次数") },
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = repsMaxText,
                                onValueChange = { repsMaxText = it.filter(Char::isDigit).take(3) },
                                singleLine = true,
                                label = { Text("最多次数") },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = clusterText,
                            onValueChange = { clusterText = it.take(12) },
                            singleLine = true,
                            label = { Text("群聚模式（如 4+4 或 5+3，留空为普通组）") }
                        )
                        if (clusterText.contains('+')) {
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                MicroLabel("段间微间歇")
                                Spacer(Modifier.weight(1f))
                                StepButton("−5") { intraSec = (intraSec - 5).coerceAtLeast(5) }
                                Spacer(Modifier.width(8.dp))
                                NumericText("${intraSec}s", size = 14)
                                Spacer(Modifier.width(8.dp))
                                StepButton("+5") { intraSec = (intraSec + 5).coerceAtMost(90) }
                            }
                        }
                    }
                    MetricType.ISOMETRIC_SEC -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = durMinText,
                                onValueChange = { durMinText = it.filter(Char::isDigit).take(4) },
                                singleLine = true,
                                label = { Text("目标秒数(下限)") },
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = durMaxText,
                                onValueChange = { durMaxText = it.filter(Char::isDigit).take(4) },
                                singleLine = true,
                                label = { Text("目标秒数(上限)") },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    MetricType.DISTANCE_M -> {
                        OutlinedTextField(
                            value = distText,
                            onValueChange = { distText = it.take(6) },
                            singleLine = true,
                            label = { Text("目标距离 米") }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = cueText,
                    onValueChange = { cueText = it.take(120) },
                    singleLine = true,
                    label = { Text("动作提示语（可选）") }
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = finalCueText,
                    onValueChange = { finalCueText = it.take(120) },
                    singleLine = true,
                    label = { Text("末轮脉冲提示语（可选）") }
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
private fun OptionChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .background(if (active) FitColors.Signal else FitColors.Surface, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        MicroLabel(label, color = if (active) FitColors.Black else FitColors.TextSecondary)
    }
}

private fun trimWeight(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
