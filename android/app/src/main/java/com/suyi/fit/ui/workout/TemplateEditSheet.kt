package com.suyi.fit.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.StepButton
import com.suyi.fit.ui.theme.FitColors

/**
 * 极简模板编辑：改重量、调组数、加自定义动作。
 * 只写模板层（workout_days / blocks / block_exercises / exercises_master），
 * logged_sets 里的历史快照永远不受影响。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplateEditSheet(
    day: PlanDay,
    onDismiss: () -> Unit,
    onSlotWeight: (String, Double?) -> Unit,
    onBlockRounds: (String, Int, Int) -> Unit,
    onAddExercise: (String, String, MetricType, Double?) -> Unit
) {
    var addTargetBlock by remember { mutableStateOf<String?>(null) }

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
            Text(
                text = "编辑 · " + day.title,
                style = androidx.compose.material3.MaterialTheme.typography.headlineMedium,
                color = FitColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            MicroLabel("只改模板，历史记录不受影响")

            day.blocks.forEach { block ->
                Spacer(Modifier.height(18.dp))
                Hairline()
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NumericText(text = block.slots.firstOrNull()?.code ?: "—", size = 13, color = FitColors.Signal)
                    Spacer(Modifier.width(8.dp))
                    MicroLabel(block.typeLabel)
                    Spacer(Modifier.weight(1f))
                    StepButton("−") {
                        val next = (block.roundsMin - 1).coerceAtLeast(1)
                        onBlockRounds(block.id, next, block.roundsMax.coerceAtLeast(next))
                    }
                    Spacer(Modifier.width(6.dp))
                    NumericText(
                        text = block.roundsMin.toString() + "-" + block.roundsMax + " 轮",
                        size = 12,
                        color = FitColors.TextSecondary,
                        modifier = Modifier.width(58.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    StepButton("+") {
                        val next = (block.roundsMax + 1).coerceAtMost(8)
                        onBlockRounds(block.id, block.roundsMin, next)
                    }
                }

                block.slots.forEach { slot ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = slot.code + " " + slot.name,
                                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                                color = FitColors.TextPrimary
                            )
                            MicroLabel(slot.targetLabel, color = FitColors.TextSecondary)
                        }
                        StepButton("−") {
                            val current = slot.targetWeightKg ?: 0.0
                            onSlotWeight(slot.id, ((current - 2.5).coerceAtLeast(0.0)))
                        }
                        Spacer(Modifier.width(6.dp))
                        NumericText(
                            text = slot.targetWeightKg?.let { trimWeight(it) } ?: "待填",
                            size = 13,
                            color = if (slot.targetWeightKg == null) FitColors.TextSecondary else FitColors.Signal,
                            modifier = Modifier.width(44.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        StepButton("+") {
                            val current = slot.targetWeightKg ?: 0.0
                            onSlotWeight(slot.id, (current + 2.5).coerceAtMost(1000.0))
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                GhostButton(
                    text = "＋ 新增动作",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { addTargetBlock = block.id }
                )
            }
            Spacer(Modifier.height(28.dp))
        }
    }

    addTargetBlock?.let { blockId ->
        AddExerciseDialog(
            onDismiss = { addTargetBlock = null },
            onConfirm = { name, metric, weight ->
                onAddExercise(blockId, name, metric, weight)
                addTargetBlock = null
            }
        )
    }
}

@Composable
private fun AddExerciseDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, MetricType, Double?) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var metric by remember { mutableStateOf(MetricType.WEIGHT_REPS) }
    var weight by remember { mutableStateOf(10.0) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FitColors.SurfaceHigh,
        title = { Text("新增动作", color = FitColors.TextPrimary) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(20) },
                    singleLine = true,
                    label = { Text("动作名称") }
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MetricChip("重量 × 次数", metric == MetricType.WEIGHT_REPS) { metric = MetricType.WEIGHT_REPS }
                    MetricChip("等长秒", metric == MetricType.ISOMETRIC_SEC) { metric = MetricType.ISOMETRIC_SEC }
                    MetricChip("距离米", metric == MetricType.DISTANCE_M) { metric = MetricType.DISTANCE_M }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MicroLabel("重量 kg")
                    Spacer(Modifier.weight(1f))
                    StepButton("−") { weight = (weight - 2.5).coerceAtLeast(0.0) }
                    Spacer(Modifier.width(8.dp))
                    NumericText(text = trimWeight(weight), size = 14)
                    Spacer(Modifier.width(8.dp))
                    StepButton("+") { weight = (weight + 2.5).coerceAtMost(1000.0) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { onConfirm(name.trim(), metric, weight) }
            ) { Text("加入", color = FitColors.Signal) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = FitColors.TextSecondary) }
        }
    )
}

@Composable
private fun MetricChip(label: String, active: Boolean, onClick: () -> Unit) {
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
