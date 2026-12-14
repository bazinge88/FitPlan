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
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.PlanSlot
import com.suyi.fit.domain.RecommendationKind
import com.suyi.fit.domain.WeightRecommendation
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

private enum class PadTarget { WEIGHT, REPS, DISTANCE, DURATION }

/**
 * 下半屏拇指操作台：缺省负重步进、多态主输入、热身组开关、单一大打卡键。
 * 所有输入都是局部 state（等长计时提升至 ViewModel 防切 Tab 丢失）；
 * 只有"完成本组"才向上派发一次事件。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetLoggerPanel(
    slot: PlanSlot,
    block: PlanBlock,
    execution: ExecutionState,
    clock: MonotonicClock,
    isoTimer: IsometricTimerState,
    lastHint: String?,
    weightRecommendation: WeightRecommendation? = null,
    onToggleIso: () -> Unit,
    onResetIso: () -> Unit,
    onAdjustIso: (Int) -> Unit,
    onSetIso: (Int) -> Unit,
    onIsoTargetReached: () -> Unit,
    onComplete: (Double?, Int?, Int?, Double?, Boolean) -> Unit,
    onPeek: () -> Unit,
    modifier: Modifier = Modifier
) {
    // 智能推荐重量优先（本次延续 / 历史主力稳固），加载前以主档/计划重量兜底零闪烁
    val activeRec = weightRecommendation?.takeIf { it.slotId == slot.id }
    val setTurnKey = Triple(slot.id, execution.roundIndex, execution.slotIndex)
    val initialWeight = activeRec?.weightKg ?: slot.latestWeightKg ?: slot.targetWeightKg
    var weightText by remember(setTurnKey) {
        mutableStateOf(initialWeight?.let { trimNumber(it) } ?: "")
    }
    var weightEditedByUser by remember(setTurnKey) { mutableStateOf(false) }
    var upgradeAdopted by remember(setTurnKey) { mutableStateOf(false) }

    LaunchedEffect(setTurnKey, activeRec) {
        if (activeRec != null && !weightEditedByUser) {
            weightText = activeRec.weightKg?.let { trimNumber(it) } ?: ""
            upgradeAdopted = false
        }
    }

    val splits = slot.clusterSplits
    val clusterStage = execution.clusterStage
    val defaultReps = if (splits.size >= 2) {
        splits.getOrNull(clusterStage) ?: slot.repsMin ?: 8
    } else {
        slot.repsMin ?: 8
    }
    var reps by remember(slot.id, clusterStage) { mutableIntStateOf(defaultReps) }
    var distanceText by remember(slot.id) { mutableStateOf(slot.distanceMeters?.let { trimNumber(it) } ?: "") }
    var padTarget by remember(slot.id) { mutableStateOf<PadTarget?>(null) }
    var isWarmup by remember(setTurnKey) { mutableStateOf(false) }

    val activeIso = if (isoTimer.slotId == slot.id) isoTimer else IsometricTimerState(slotId = slot.id)
    var isoElapsedMs by remember(slot.id, activeIso.running, activeIso.accumulatedMs, activeIso.startedElapsedMs) {
        mutableStateOf(activeIso.currentElapsedMs(clock.elapsedRealtimeMs()))
    }
    val targetDurationSec = slot.durationMin
    LaunchedEffect(activeIso.running, activeIso.startedElapsedMs, activeIso.accumulatedMs, slot.id) {
        if (!activeIso.running) {
            isoElapsedMs = activeIso.accumulatedMs
            return@LaunchedEffect
        }
        while (true) {
            val current = activeIso.currentElapsedMs(clock.elapsedRealtimeMs())
            isoElapsedMs = current
            if (targetDurationSec != null && !activeIso.targetAlerted && current >= targetDurationSec * 1_000L) {
                onIsoTargetReached()
            }
            delay(100L)
        }
    }

    val inClusterMiddle = splits.size >= 2 && clusterStage > 0

    val showFinalCue = !isWarmup && slot.finalCueText != null && execution.isFinalSetOfBlock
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
            // 热身组开关：群聚中途不显示，避免打断分段节奏
            if (!inClusterMiddle) {
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .border(
                            1.dp,
                            if (isWarmup) FitColors.Success else FitColors.Hairline,
                            RoundedCornerShape(2.dp)
                        )
                        .background(
                            if (isWarmup) FitColors.Success.copy(alpha = 0.14f) else Color.Transparent,
                            RoundedCornerShape(2.dp)
                        )
                        .clickable { isWarmup = !isWarmup }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    MicroLabel("热身", color = if (isWarmup) FitColors.Success else FitColors.TextSecondary)
                }
            }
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
        if (lastHint != null) {
            Spacer(Modifier.height(4.dp))
            MicroLabel(
                text = lastHint,
                color = FitColors.TextSecondary,
                modifier = Modifier.clickable(onClick = onPeek)
            )
        }
        if (isWarmup) {
            Spacer(Modifier.height(6.dp))
            MicroLabel("热身模式 · 不推进正式轮次，不计入容量与 PR", color = FitColors.Success)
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

        // ---- 智能负重推荐提示 / 一键进阶建议 ----
        if (!isWarmup && activeRec != null) {
            val upKg = activeRec.suggestedUpKg
            val baseKg = activeRec.weightKg
            if (activeRec.kind == RecommendationKind.PROGRESS_UP && upKg != null && baseKg != null) {
                val stepLabel = activeRec.stepKg?.let { "+" + Invariants.formatWeight(it) } ?: ""
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (upgradeAdopted) FitColors.Success else FitColors.Signal,
                            RoundedCornerShape(2.dp)
                        )
                        .background(
                            if (upgradeAdopted) FitColors.Success.copy(alpha = 0.12f)
                            else FitColors.Signal.copy(alpha = 0.10f),
                            RoundedCornerShape(2.dp)
                        )
                        .clickable {
                            if (upgradeAdopted) {
                                weightText = trimNumber(baseKg)
                                upgradeAdopted = false
                                weightEditedByUser = false
                            } else {
                                weightText = trimNumber(upKg)
                                upgradeAdopted = true
                                weightEditedByUser = true
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        MicroLabel(
                            text = if (upgradeAdopted) {
                                "已切进阶 ${Invariants.formatWeight(upKg)}kg（原 ${Invariants.formatWeight(baseKg)}kg）"
                            } else {
                                "明显进步 · 可尝试 ${Invariants.formatWeight(upKg)}kg ($stepLabel)"
                            },
                            color = if (upgradeAdopted) FitColors.Success else FitColors.Signal
                        )
                        activeRec.reason?.let { reason ->
                            Spacer(Modifier.height(2.dp))
                            MicroLabel(reason, color = FitColors.TextSecondary)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    MicroLabel(
                        text = if (upgradeAdopted) "还原" else "采纳",
                        color = if (upgradeAdopted) FitColors.TextSecondary else FitColors.Signal
                    )
                }
                Spacer(Modifier.height(10.dp))
            } else if (activeRec.reason != null) {
                MicroLabel(activeRec.reason, color = FitColors.TextSecondary)
                Spacer(Modifier.height(6.dp))
            }
        }

        // ---- 重量行（渐进式缺省负重） ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            MicroLabel(if (slot.metric == MetricType.WEIGHT_REPS) "负重 kg" else "附加负重 kg")
            Spacer(Modifier.weight(1f))
            StepButton("−5") {
                weightText = adjustWeight(weightText, -5.0)
                weightEditedByUser = true
                upgradeAdopted = false
            }
            Spacer(Modifier.width(6.dp))
            StepButton("−2.5") {
                weightText = adjustWeight(weightText, -2.5)
                weightEditedByUser = true
                upgradeAdopted = false
            }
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
            StepButton("+2.5") {
                weightText = adjustWeight(weightText, 2.5)
                weightEditedByUser = true
                upgradeAdopted = false
            }
            Spacer(Modifier.width(6.dp))
            StepButton("+5") {
                weightText = adjustWeight(weightText, 5.0)
                weightEditedByUser = true
                upgradeAdopted = false
            }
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
                running = activeIso.running,
                elapsedMs = isoElapsedMs,
                targetSec = slot.durationMin,
                onToggle = onToggleIso,
                onReset = onResetIso,
                onMinus = { onAdjustIso(-5) },
                onPlus = { onAdjustIso(5) },
                onTap = { padTarget = PadTarget.DURATION }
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
            isWarmup -> "记录热身组"
            inClusterMiddle -> "完成第 " + (clusterStage + 1) + " 段 / " + splits.size
            slot.isCluster -> "完成本组 " + slot.clusterPattern
            else -> "完成本组"
        }
        SignalButton(
            text = buttonLabel,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val weight = weightText.toDoubleOrNull()?.let { snapToHalf(it) }
                val warmupNow = isWarmup
                when (slot.metric) {
                    MetricType.WEIGHT_REPS -> onComplete(weight, reps, null, null, warmupNow)
                    MetricType.ISOMETRIC_SEC -> {
                        val measuredSec = (isoElapsedMs / 1000L).toInt()
                        val finalSec = if (measuredSec > 0) measuredSec else (slot.durationMin ?: 1)
                        onComplete(weight, null, finalSec, null, warmupNow)
                    }
                    MetricType.DISTANCE_M -> onComplete(weight, null, null, distanceText.toDoubleOrNull(), warmupNow)
                }
                // 热身组打完后自动退出热身并恢复正式组推荐重量，省去手动调回
                if (warmupNow) {
                    isWarmup = false
                    weightEditedByUser = false
                    upgradeAdopted = false
                    val formalWeight = activeRec?.weightKg ?: slot.latestWeightKg ?: slot.targetWeightKg
                    weightText = formalWeight?.let { trimNumber(it) } ?: ""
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
            PadTarget.DURATION -> Triple("保持秒数", "秒", false)
        }
        val initial = when (target) {
            PadTarget.WEIGHT -> weightText
            PadTarget.REPS -> reps.toString()
            PadTarget.DISTANCE -> distanceText
            PadTarget.DURATION -> (isoElapsedMs / 1000L).toInt().takeIf { it > 0 }?.toString() ?: ""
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
                        PadTarget.WEIGHT -> {
                            weightText = snapToHalf(raw.toDoubleOrNull() ?: 0.0).let(::trimNumber)
                            weightEditedByUser = true
                            upgradeAdopted = false
                        }
                        PadTarget.REPS -> reps = (raw.toIntOrNull() ?: reps).coerceIn(1, 999)
                        PadTarget.DISTANCE -> distanceText = trimNumber(raw.toDoubleOrNull() ?: 0.0)
                        PadTarget.DURATION -> onSetIso(raw.toIntOrNull() ?: 0)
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
private fun IsometricRow(
    running: Boolean,
    elapsedMs: Long,
    targetSec: Int?,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    onTap: () -> Unit
) {
    val reached = targetSec != null && elapsedMs >= targetSec * 1_000L
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(
            modifier = Modifier
                .background(FitColors.SurfaceHigh, RoundedCornerShape(2.dp))
                .clickable(enabled = !running, onClick = onTap)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            MicroLabel(
                text = when {
                    reached -> "已达标 · " + targetSec + " 秒"
                    targetSec != null -> "目标 " + targetSec + " 秒（点此手填）"
                    else -> "等长计时（点此手填）"
                },
                color = if (reached) FitColors.Success else FitColors.TextSecondary
            )
            NumericText(
                text = formatSeconds(elapsedMs),
                size = 28,
                color = when {
                    reached -> FitColors.Success
                    running -> FitColors.Signal
                    else -> FitColors.TextPrimary
                }
            )
        }
        Spacer(Modifier.weight(1f))
        if (!running && elapsedMs > 0L) {
            StepButton("−5") { onMinus() }
            Spacer(Modifier.width(6.dp))
            StepButton("+5") { onPlus() }
            Spacer(Modifier.width(6.dp))
        }
        GhostButton(
            text = if (running) "暂停" else if (elapsedMs > 0L) "继续" else "计时",
            modifier = Modifier.width(84.dp),
            onClick = onToggle
        )
        if (!running && elapsedMs > 0L) {
            Spacer(Modifier.width(6.dp))
            StepButton("↺") { onReset() }
        }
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
