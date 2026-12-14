package com.suyi.fit.ui.workout

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.PlanSlot
import com.suyi.fit.domain.fsm.ExecutionState
import com.suyi.fit.platform.MonotonicClock
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumberPad
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.SignalButton
import com.suyi.fit.ui.components.StepButton
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.numericStyle
import kotlinx.coroutines.delay
import kotlin.math.roundToLong

private enum class PadTarget { WEIGHT, REPS, DISTANCE }

/**
 * 下半屏拇指操作台：缺省负重步进、多态主输入、单一大打卡键。
 * 所有输入都是局部 state，不改状态机；只有"完成本组"才向上派发一次事件。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetLoggerPanel(
    slot: PlanSlot,
    block: PlanBlock,
    execution: ExecutionState,
    clock: MonotonicClock,
    onComplete: (Double?, Int?, Int?, Double?) -> Unit,
    onPeek: () -> Unit,
    modifier: Modifier = Modifier
) {
    // 上次实际使用重量优先，其次才是计划目标重量 —— 这才叫"智能预填"
    val initialWeight = slot.latestWeightKg ?: slot.targetWeightKg
    var weightText by remember(slot.id, slot.latestWeightKg) {
        mutableStateOf(initialWeight?.let { trimNumber(it) } ?: "")
    }
    var reps by remember(slot.id) { mutableIntStateOf(slot.repsMin ?: 8) }
    var distanceText by remember(slot.id) { mutableStateOf(slot.distanceMeters?.let { trimNumber(it) } ?: "") }
    var padTarget by remember(slot.id) { mutableStateOf<PadTarget?>(null) }

    // 等长计时：单调时钟派生，息屏不漂移
    var running by remember(slot.id) { mutableStateOf(false) }
    var startedAt by remember(slot.id) { mutableStateOf(0L) }
    var elapsedMs by remember(slot.id) { mutableStateOf(0L) }
    LaunchedEffect(running, slot.id) {
        if (!running) return@LaunchedEffect
        while (running) {
            elapsedMs = (clock.elapsedRealtimeMs() - startedAt).coerceAtLeast(0L)
            delay(100L)
        }
    }

    val splits = slot.clusterSplits
    val clusterStage = execution.clusterStage
    val inClusterMiddle = splits.size >= 2 && clusterStage > 0

    val showFinalCue = slot.finalCueText != null && execution.isFinalSetOfBlock
    val pulse = rememberInfiniteTransition(label = "finalCue")
    val pulseAlpha by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "finalCueAlpha"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(FitColors.Surface, RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MicroLabel(slot.code, color = FitColors.Signal)
            Spacer(Modifier.width(8.dp))
            Text(
                text = slot.name,
                style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                color = FitColors.TextPrimary,
                modifier = Modifier.weight(1f)
            )
            SparklineButton(onClick = onPeek)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            MicroLabel(slot.targetLabel, color = FitColors.TextSecondary)
            if (slot.cueText != null) {
                Spacer(Modifier.width(8.dp))
                MicroLabel("· " + slot.cueText, color = FitColors.TextSecondary)
            }
        }

        if (showFinalCue) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .border(1.dp, FitColors.Signal.copy(alpha = pulseAlpha), RoundedCornerShape(2.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = slot.finalCueText ?: "",
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    color = FitColors.Signal
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // ---- 重量行（渐进式缺省负重） ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            MicroLabel(if (slot.metric == MetricType.WEIGHT_REPS) "负重 kg" else "附加负重 kg")
            Spacer(Modifier.weight(1f))
            StepButton("−5") { weightText = adjustWeight(weightText, -5.0) }
            Spacer(Modifier.width(6.dp))
            StepButton("−2.5") { weightText = adjustWeight(weightText, -2.5) }
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .width(86.dp)
                    .height(48.dp)
                    .background(FitColors.SurfaceHigh, RoundedCornerShape(2.dp))
                    .clickable { padTarget = PadTarget.WEIGHT },
                contentAlignment = Alignment.Center
            ) {
                NumericText(
                    text = weightText.ifEmpty { "待填" },
                    size = 20,
                    color = if (weightText.isEmpty()) FitColors.TextSecondary else FitColors.Signal
                )
            }
            Spacer(Modifier.width(6.dp))
            StepButton("+2.5") { weightText = adjustWeight(weightText, 2.5) }
            Spacer(Modifier.width(6.dp))
            StepButton("+5") { weightText = adjustWeight(weightText, 5.0) }
        }

        Spacer(Modifier.height(12.dp))

        // ---- 多态主输入 ----
        when (slot.metric) {
            MetricType.WEIGHT_REPS -> RepsRow(
                reps = reps,
                onMinus = { reps = (reps - 1).coerceAtLeast(1) },
                onPlus = { reps = (reps + 1).coerceAtMost(999) },
                onTap = { padTarget = PadTarget.REPS }
            )

            MetricType.ISOMETRIC_SEC -> IsometricRow(
                running = running,
                elapsedMs = elapsedMs,
                targetMinutes = slot.durationMin,
                onToggle = {
                    if (running) {
                        running = false
                    } else {
                        elapsedMs = 0L
                        startedAt = clock.elapsedRealtimeMs()
                        running = true
                    }
                }
            )

            MetricType.DISTANCE_M -> DistanceRow(
                distanceText = distanceText,
                onMinus = { distanceText = adjustWeight(distanceText, -5.0) },
                onPlus = { distanceText = adjustWeight(distanceText, 5.0) },
                onTap = { padTarget = PadTarget.DISTANCE }
            )
        }

        Spacer(Modifier.height(14.dp))

        val buttonLabel = when {
            inClusterMiddle -> "完成第 " + (clusterStage + 1) + " 段 / " + splits.size
            slot.isCluster -> "完成本组 " + slot.clusterPattern
            else -> "完成本组"
        }
        SignalButton(
            text = buttonLabel,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val weight = weightText.toDoubleOrNull()?.let { snapToHalf(it) }
                when (slot.metric) {
                    MetricType.WEIGHT_REPS -> onComplete(weight, reps, null, null)
                    MetricType.ISOMETRIC_SEC -> onComplete(weight, null, (elapsedMs / 1000L).toInt().coerceAtLeast(1), null)
                    MetricType.DISTANCE_M -> onComplete(weight, null, null, distanceText.toDoubleOrNull())
                }
                if (slot.metric == MetricType.ISOMETRIC_SEC) {
                    running = false
                    elapsedMs = 0L
                }
            }
        )
    }

    if (padTarget != null) {
        val target = padTarget!!
        val (title, unit, decimal) = when (target) {
            PadTarget.WEIGHT -> Triple("负重", "kg", true)
            PadTarget.REPS -> Triple("次数", "次", false)
            PadTarget.DISTANCE -> Triple("距离", "米", true)
        }
        val initial = when (target) {
            PadTarget.WEIGHT -> weightText
            PadTarget.REPS -> reps.toString()
            PadTarget.DISTANCE -> distanceText
        }
        ModalBottomSheet(
            onDismissRequest = { padTarget = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = FitColors.Black
        ) {
            NumberPad(
                title = title,
                initial = initial,
                allowDecimal = decimal,
                unit = unit,
                onCancel = { padTarget = null },
                onConfirm = { raw ->
                    when (target) {
                        PadTarget.WEIGHT -> weightText = snapToHalf(raw.toDoubleOrNull() ?: 0.0).let(::trimNumber)
                        PadTarget.REPS -> reps = (raw.toIntOrNull() ?: reps).coerceIn(1, 999)
                        PadTarget.DISTANCE -> distanceText = trimNumber(raw.toDoubleOrNull() ?: 0.0)
                    }
                    padTarget = null
                }
            )
        }
    }
}

@Composable
private fun RepsRow(reps: Int, onMinus: () -> Unit, onPlus: () -> Unit, onTap: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        MicroLabel("次数")
        Spacer(Modifier.weight(1f))
        StepButton("−") { onMinus() }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .width(96.dp)
                .height(56.dp)
                .background(FitColors.SurfaceHigh, RoundedCornerShape(2.dp))
                .clickable(onClick = onTap),
            contentAlignment = Alignment.Center
        ) {
            NumericText(text = reps.toString(), size = 28)
        }
        Spacer(Modifier.width(8.dp))
        StepButton("+") { onPlus() }
    }
}

@Composable
private fun IsometricRow(running: Boolean, elapsedMs: Long, targetMinutes: Int?, onToggle: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column {
            MicroLabel(if (targetMinutes != null) "目标 " + targetMinutes + " 秒" else "等长计时")
            NumericText(
                text = formatSeconds(elapsedMs),
                size = 30,
                color = if (running) FitColors.Signal else FitColors.TextPrimary
            )
        }
        Spacer(Modifier.weight(1f))
        GhostButton(
            text = if (running) "暂停" else "开始计时",
            modifier = Modifier.width(120.dp),
            onClick = onToggle
        )
    }
}

@Composable
private fun DistanceRow(distanceText: String, onMinus: () -> Unit, onPlus: () -> Unit, onTap: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        MicroLabel("距离 米")
        Spacer(Modifier.weight(1f))
        StepButton("−5") { onMinus() }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .width(96.dp)
                .height(56.dp)
                .background(FitColors.SurfaceHigh, RoundedCornerShape(2.dp))
                .clickable(onClick = onTap),
            contentAlignment = Alignment.Center
        ) {
            NumericText(text = distanceText.ifEmpty { "0" }, size = 24)
        }
        Spacer(Modifier.width(8.dp))
        StepButton("+5") { onPlus() }
    }
}

/** 动作标题旁的紧凑趋势入口：手绘迷你折线，零图标库依赖。 */
@Composable
private fun SparklineButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(24.dp)) {
            val points = listOf(0.1f, 0.55f, 0.35f, 0.8f, 0.65f)
            val path = Path()
            points.forEachIndexed { index, value ->
                val x = size.width * index / (points.size - 1).toFloat()
                val y = size.height * (1f - value)
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color = FitColors.TextSecondary, style = Stroke(width = 2f, cap = StrokeCap.Round))
            drawCircle(
                color = FitColors.Signal,
                radius = 3f,
                center = Offset(size.width, size.height * 0.35f)
            )
        }
    }
}

private fun adjustWeight(current: String, delta: Double): String {
    val value = current.toDoubleOrNull() ?: 0.0
    return trimNumber((snapToHalf(value + delta)).coerceIn(0.0, 1000.0))
}

private fun snapToHalf(value: Double): Double = (value * 2.0).roundToLong() / 2.0

private fun trimNumber(value: Double): String {
    val snapped = snapToHalf(value)
    return if (snapped == snapped.toLong().toDouble()) snapped.toLong().toString() else snapped.toString()
}

private fun formatSeconds(ms: Long): String {
    val total = ms / 1000L
    val minutes = total / 60
    val seconds = total % 60
    return if (minutes > 0) minutes.toString() + ":" + seconds.toString().padStart(2, '0') + "s" else seconds.toString() + "s"
}
