package com.suyi.fit.ui.workout

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.suyi.fit.domain.EffortLevel
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlateMath
import com.suyi.fit.domain.PlateSolution
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.SessionStatus
import com.suyi.fit.domain.PlanSlot
import com.suyi.fit.domain.RecommendationKind
import com.suyi.fit.domain.WarmupPlanner
import com.suyi.fit.domain.WeightRecommendation
import com.suyi.fit.domain.fsm.ExecutionState
import com.suyi.fit.platform.MonotonicClock
import com.suyi.fit.ui.components.FitCard
import com.suyi.fit.ui.components.FitIcon
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.IconAction
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumberPad
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.SignalButton
import com.suyi.fit.ui.components.StepButton
import com.suyi.fit.ui.components.fitPressScale
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens
import com.suyi.fit.ui.theme.numericStyle
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private enum class PadTarget { WEIGHT, REPS, DISTANCE, DURATION }

/**
 * 下半屏拇指操作台（极简克制版）：
 * 仅在首屏保留动作名、核心负重/次数输入与「完成本组」主按钮；
 * 推荐详情、装片明细与热身建议均以轻量单行或折叠披露呈现，触控热区 >= 48dp。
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
    prHint: String? = null,
    barWeightKg: Double = 20.0,
    availablePlatesKg: List<Double> = PlateMath.DEFAULT_PLATES,
    onToggleIso: () -> Unit,
    onResetIso: () -> Unit,
    onAdjustIso: (Int) -> Unit,
    onSetIso: (Int) -> Unit,
    onIsoTargetReached: () -> Unit,
    onComplete: (Double?, Int?, Int?, Double?, Boolean, Int?) -> Unit,
    onSkipSet: () -> Unit,
    onOpenVideo: ((Int) -> Unit) -> Unit,
    onPeek: () -> Unit,
    onSwitch: () -> Unit,
    onResume: () -> Unit,
    header: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    appliedVideoReps: Pair<String, Int>? = null,
    onConsumeAppliedVideoReps: () -> Unit = {}
) {
    val activeRec = weightRecommendation?.takeIf { it.slotId == slot.id }
    val setTurnKey = "${execution.sessionId}/${slot.id}/${execution.roundIndex}/${execution.slotIndex}"
    val initialWeight = activeRec?.weightKg ?: slot.latestWeightKg ?: slot.targetWeightKg
    var weightText by rememberSaveable(setTurnKey) {
        mutableStateOf(initialWeight?.let { trimNumber(it) } ?: "")
    }
    var weightEditedByUser by rememberSaveable(setTurnKey) { mutableStateOf(false) }
    var upgradeAdopted by rememberSaveable(setTurnKey) { mutableStateOf(false) }
    var recExpanded by rememberSaveable(setTurnKey) { mutableStateOf(false) }
    var effort by rememberSaveable(setTurnKey, execution.clusterStage) { mutableStateOf<EffortLevel?>(null) }
    var warmupBaseKg by rememberSaveable(setTurnKey) { mutableStateOf<Double?>(null) }
    var plateSheetOpen by remember { mutableStateOf(false) }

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
    var reps by rememberSaveable(slot.id, clusterStage) { mutableIntStateOf(defaultReps) }
    LaunchedEffect(appliedVideoReps, slot.exerciseId) {
        val applied = appliedVideoReps ?: return@LaunchedEffect
        if (applied.first == slot.exerciseId && slot.metric == MetricType.WEIGHT_REPS) {
            reps = applied.second.coerceIn(1, 999)
        }
        onConsumeAppliedVideoReps()
    }
    var distanceText by rememberSaveable(slot.id) { mutableStateOf(slot.distanceMeters?.let { trimNumber(it) } ?: "") }
    var padTarget by remember(slot.id) { mutableStateOf<PadTarget?>(null) }
    var formalReps by rememberSaveable(setTurnKey) { mutableIntStateOf(defaultReps) }
    var isWarmup by rememberSaveable(setTurnKey) { mutableStateOf(false) }

    val applyWeight: (String) -> Unit = { weightText = it }

    val activeIso = if (isoTimer.slotId == slot.id) isoTimer else IsometricTimerState(slotId = slot.id)
    var isoElapsedMs by remember(slot.id, activeIso.running, activeIso.accumulatedMs, activeIso.startedElapsedMs) {
        mutableStateOf(activeIso.currentElapsedMs(clock.elapsedRealtimeMs()))
    }
    val targetDurationSec = slot.durationMin
    LaunchedEffect(activeIso.running, activeIso.startedElapsedMs, activeIso.accumulatedMs, activeIso.targetAlerted, slot.id) {
        if (!activeIso.running) {
            isoElapsedMs = activeIso.accumulatedMs
            return@LaunchedEffect
        }
        val targetMs = targetDurationSec?.times(1_000L)
        while (true) {
            val current = activeIso.currentElapsedMs(clock.elapsedRealtimeMs())
            isoElapsedMs = current
            if (targetMs != null && !activeIso.targetAlerted && current >= targetMs) {
                onIsoTargetReached()
            }
            // 等长计时文本只显示整秒：在下一个整秒或达标时刻唤醒，避免 100ms 轮询。
            val nextSecond = (current / 1_000L + 1L) * 1_000L
            val next = if (targetMs != null && targetMs > current) minOf(nextSecond, targetMs) else nextSecond
            delay((next - current).coerceIn(16L, 1_000L))
        }
    }

    val inClusterMiddle = splits.size >= 2 && clusterStage > 0

    val showFinalCue = !isWarmup && slot.finalCueText != null && execution.isFinalSetOfBlock

    val weightValue = weightText.toDoubleOrNull()?.let { snapToHalf(it) }
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.suyi.fit.FitApp
    androidx.compose.runtime.SideEffect {
        app.notifications.updateInput(execution, weightValue, reps, isWarmup, effort?.rpe)
    }
    val liveE1rm = if (slot.metric == MetricType.WEIGHT_REPS && !isWarmup) {
        Invariants.epleyOneRepMax(weightValue, reps)
    } else {
        null
    }
    val bestE1rm = if (prHint != null && prHint.contains("e1RM", ignoreCase = true)) {
        parsePrNumber(prHint)
    } else {
        null
    }
    val newPr = liveE1rm != null && bestE1rm != null && liveE1rm > bestE1rm + 0.05
    val bestSegment = if (liveE1rm != null && prHint != null) prHint.replace("e1RM ", "") else prHint
    val estimateLine = buildList {
        if (liveE1rm != null) add("e1RM " + formatOneDecimal(liveE1rm) + "kg")
        if (bestSegment != null) add(bestSegment)
    }.joinToString(" · ")
    val plateSolution = remember(slot.metric, weightValue, barWeightKg, availablePlatesKg) {
        if (slot.metric == MetricType.WEIGHT_REPS && barWeightKg > 0.0 &&
            weightValue != null && weightValue >= barWeightKg
        ) PlateMath.solve(weightValue, barWeightKg, availablePlatesKg) else null
    }
    val plateLine = plateSolution?.let { plateSummary(it) }
    val warmupBase = warmupBaseKg ?: weightValue
    val warmupPlan = if (slot.metric == MetricType.WEIGHT_REPS && isWarmup && warmupBase != null && warmupBase > 0.0) {
        WarmupPlanner.plan(warmupBase)
    } else {
        emptyList()
    }

    val scroll = rememberScrollState()
    LaunchedEffect(setTurnKey, clusterStage, execution.rest != null) {
        scroll.scrollTo(0)
    }
    Column(modifier) {
        Column(Modifier.weight(1f).verticalScroll(scroll)) {
            header()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        FitColors.Surface,
                        RoundedCornerShape(FitDimens.CardRadius)
                    )
                    .padding(horizontal = FitDimens.CardPadding, vertical = FitDimens.CardPadding)
            ) {
                // ---- 标题行：序号 · 动作名 + 热身切换 + 历史曲线 ----
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NumericText(
                        text = slot.code,
                        size = 14,
                        color = FitColors.Signal,
                        weight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = slot.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = FitColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (!inClusterMiddle) {
                        PanelChip(
                            text = "热身",
                            active = isWarmup,
                            activeColor = FitColors.Success,
                            onClick = {
                                val next = !isWarmup
                                if (next) formalReps = reps else {
                                    reps = formalReps
                                    weightText = warmupBaseKg?.let(::trimNumber).orEmpty()
                                }
                                isWarmup = next
                                warmupBaseKg = if (next) {
                                    weightText.toDoubleOrNull()?.let { snapToHalf(it) }
                                } else {
                                    null
                                }
                            }
                        )
                    }
                    IconAction(
                        icon = FitIcon.VIDEO,
                        contentDescription = "动作录像与视频分析",
                        onClick = {
                            onOpenVideo { counted ->
                                if (slot.metric == MetricType.WEIGHT_REPS) {
                                    reps = counted.coerceIn(1, 999)
                                }
                            }
                        }
                    )
                    IconAction(
                        icon = FitIcon.TREND,
                        contentDescription = "查看历史成绩与曲线",
                        onClick = onPeek
                    )
                }

                // ---- 轻量目标 / 上次参考行 ----
                val metaSummary = buildList {
                    if (slot.targetLabel.isNotBlank()) add(slot.targetLabel)
                    if (lastHint != null) add(lastHint)
                }.joinToString(" · ")
                if (metaSummary.isNotBlank()) {
                    Text(
                        text = metaSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = FitColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(enabled = lastHint != null, onClick = onPeek)
                    )
                }
                if (isWarmup) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "热身组不计入正式轮次与容量",
                        style = MaterialTheme.typography.bodySmall,
                        color = FitColors.Success
                    )
                }

                if (showFinalCue) {
                    Spacer(Modifier.height(FitDimens.GapXs))
                    FinalCuePulse(text = slot.finalCueText ?: "")
                }

                Spacer(Modifier.height(FitDimens.GapSm))

                // ---- 负重建议：默认折叠为一行可点提示，展开看原因与采纳 ----
                if (!isWarmup && activeRec != null) {
                    val upKg = activeRec.suggestedUpKg
                    val baseKg = activeRec.weightKg
                    if (activeRec.kind == RecommendationKind.PROGRESS_UP && upKg != null && baseKg != null) {
                        val stepLabel = activeRec.stepKg?.let { "+" + Invariants.formatWeight(it) } ?: ""
                        val headline = if (upgradeAdopted) {
                            "已采纳进阶 " + Invariants.formatWeight(upKg) + "kg（原 " + Invariants.formatWeight(baseKg) + "kg）"
                        } else {
                            "建议尝试 " + Invariants.formatWeight(upKg) + "kg (" + stepLabel + ")"
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(FitDimens.SmallRadius))
                                .background(
                                    if (upgradeAdopted) FitColors.Success.copy(alpha = 0.10f)
                                    else FitColors.SurfaceHigh
                                )
                                .clickable { recExpanded = !recExpanded }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (upgradeAdopted) FitColors.Success else FitColors.Signal)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = headline,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (upgradeAdopted) FitColors.Success else FitColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (recExpanded) "收起" else if (upgradeAdopted) "还原" else "查看",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (upgradeAdopted) FitColors.TextSecondary else FitColors.Signal
                                )
                            }
                            AnimatedVisibility(visible = recExpanded) {
                                Column(Modifier.padding(top = 8.dp)) {
                                    activeRec.reason?.let { reason ->
                                        Text(
                                            text = reason,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = FitColors.TextSecondary
                                        )
                                        Spacer(Modifier.height(8.dp))
                                    }
                                    GhostButton(
                                        text = if (upgradeAdopted) "还原 " + Invariants.formatWeight(baseKg) + "kg" else "采纳 " + Invariants.formatWeight(upKg) + "kg",
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            if (upgradeAdopted) {
                                                applyWeight(trimNumber(baseKg))
                                                upgradeAdopted = false
                                                weightEditedByUser = false
                                            } else {
                                                applyWeight(trimNumber(upKg))
                                                upgradeAdopted = true
                                                weightEditedByUser = true
                                            }
                                        }
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(FitDimens.GapSm))
                    } else if (activeRec.reason != null) {
                        Text(
                            text = activeRec.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = FitColors.TextTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(FitDimens.GapXs))
                    }
                }

                // ---- 负重核心输入 ----
                val fontScale = LocalDensity.current.fontScale
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val wide = maxWidth >= 322.dp && fontScale <= 1.15f
                    fun step(delta: Double) {
                        applyWeight(adjustWeight(weightText, delta))
                        weightEditedByUser = true
                        upgradeAdopted = false
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MicroLabel(if (slot.metric == MetricType.WEIGHT_REPS) "负重 kg" else "附加 kg")
                        Spacer(Modifier.width(8.dp))
                        if (wide) {
                            StepButton("−5") { step(-5.0) }
                            Spacer(Modifier.width(4.dp))
                        }
                        StepButton("−2.5") { step(-2.5) }
                        Spacer(Modifier.width(4.dp))
                        Box(
                            Modifier.weight(1f).height(54.dp)
                                .clip(RoundedCornerShape(FitDimens.ControlRadius))
                                .background(FitColors.Signal.copy(alpha = .11f))
                                .clickable { padTarget = PadTarget.WEIGHT },
                            contentAlignment = Alignment.Center
                        ) {
                            NumericText(weightText.ifEmpty { "待填" }, size = if (weightText.length > 4) 19 else 24,
                                color = FitColors.Signal)
                        }
                        Spacer(Modifier.width(4.dp))
                        StepButton("+2.5") { step(2.5) }
                        if (wide) {
                            Spacer(Modifier.width(4.dp))
                            StepButton("+5") { step(5.0) }
                        }
                    }
                }

                // ---- 极简装片提示行（点击展开装片明细 Sheet） ----
                if (plateSolution != null && plateLine != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(FitDimens.SmallRadius))
                            .clickable { plateSheetOpen = true }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FitIcon(
                            FitIcon.PLATE,
                            tint = if (plateSolution.feasible) FitColors.TextTertiary else FitColors.Danger,
                            size = 14.dp
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = plateLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (plateSolution.feasible) FitColors.TextTertiary else FitColors.Danger,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                } else {
                    Spacer(Modifier.height(FitDimens.GapSm))
                }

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
                        onMinus = { distanceText = adjustWeight(distanceText, -5.0, min = 0.0, max = Invariants.MAX_DISTANCE_M) },
                        onPlus = { distanceText = adjustWeight(distanceText, 5.0, min = 0.0, max = Invariants.MAX_DISTANCE_M) },
                        onTap = { padTarget = PadTarget.DISTANCE }
                    )
                }

                // ---- live e1RM 与历史最佳合并单行 ----
                if (!isWarmup && estimateLine.isNotEmpty()) {
                    Spacer(Modifier.height(FitDimens.GapXs))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(FitDimens.SmallRadius))
                            .clickable(onClick = onPeek)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (newPr) "$estimateLine · 新 PR" else estimateLine,
                            style = numericStyle(12, FontWeight.Medium),
                            color = if (newPr) FitColors.Pr else FitColors.TextTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // ---- 轻量 RPE 三档（单行内联，无额外徽标） ----
                if (!isWarmup) {
                    Spacer(Modifier.height(FitDimens.GapXs))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MicroLabel("强度", color = FitColors.TextTertiary)
                        Spacer(Modifier.width(12.dp))
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(FitDimens.ControlRadius))
                                .background(FitColors.SurfaceHigh)
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            EffortLevel.entries.forEach { level ->
                                val active = level == effort
                                val tint = effortColor(level)
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(FitDimens.SmallRadius))
                                        .background(if (active) tint.copy(alpha = 0.22f) else Color.Transparent)
                                        .clickable { effort = if (active) null else level },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = level.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (active) tint else FitColors.TextSecondary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                // ---- 热身建议 chips（仅热身模式显示，一键填入重量与次数） ----
                if (isWarmup && slot.metric == MetricType.WEIGHT_REPS) {
                    Spacer(Modifier.height(FitDimens.GapSm))
                    if (warmupPlan.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            warmupPlan.forEach { warmupSet ->
                                val chipText = trimNumber(warmupSet.weightKg)
                                SuggestionChip(
                                    text = warmupSet.percent.toString() + "% · " + trimPlate(warmupSet.weightKg) +
                                        "kg×" + warmupSet.reps,
                                    active = weightText == chipText,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        weightText = chipText
                                        reps = warmupSet.reps
                                        warmupBaseKg = warmupBase
                                        weightEditedByUser = true
                                        upgradeAdopted = false
                                    }
                                )
                            }
                        }
                    } else {
                        MicroLabel("填入工作重量后给出 40% / 60% / 80% 热身建议", color = FitColors.TextTertiary)
                    }
                }

                Spacer(Modifier.height(FitDimens.GapMd))

            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GhostButton("跳过本组", Modifier.weight(1f), onClick = onSkipSet)
                GhostButton("顺序与切换", Modifier.weight(1f), onClick = onSwitch)
            }
        }
        Spacer(Modifier.height(10.dp))
        val buttonLabel = when {
            execution.status == SessionStatus.PAUSED -> "继续训练"
            execution.pendingOptionalRound -> "请先选择是否加轮"
            slot.metric == MetricType.DISTANCE_M && (distanceText.toDoubleOrNull() ?: 0.0) <= 0 -> "请填写距离"
            isWarmup -> "记录热身组"
            slot.metric == MetricType.ISOMETRIC_SEC && isoElapsedMs < 1000L -> "按目标记录 ${slot.durationMin ?: 1} 秒"
            inClusterMiddle -> "完成第 " + (clusterStage + 1) + " 段 / " + splits.size
            slot.isCluster -> "完成第 1 段 / " + splits.size
            else -> "完成本组"
        }
        SignalButton(
            text = buttonLabel,
            enabled = execution.status == SessionStatus.PAUSED || (!execution.pendingOptionalRound &&
                (slot.metric != MetricType.DISTANCE_M || (distanceText.toDoubleOrNull() ?: 0.0) > 0)),
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).height(72.dp),
            onClick = {
                if (execution.status == SessionStatus.PAUSED) {
                    onResume()
                    return@SignalButton
                }
                val weight = weightText.toDoubleOrNull()?.let { snapToHalf(it) }
                val warmupNow = isWarmup
                val rpeNow = if (warmupNow) null else effort?.rpe
                when (slot.metric) {
                    MetricType.WEIGHT_REPS -> onComplete(weight, reps, null, null, warmupNow, rpeNow)
                    MetricType.ISOMETRIC_SEC -> {
                        val liveMs = if (activeIso.running) {
                            activeIso.currentElapsedMs(clock.elapsedRealtimeMs())
                        } else {
                            isoElapsedMs
                        }
                        val measuredSec = (liveMs / 1000L).toInt()
                        val finalSec = Invariants.clampDurationSec(measuredSec.takeIf { it > 0 } ?: slot.durationMin ?: 1)
                        onComplete(weight, null, finalSec, null, warmupNow, rpeNow)
                    }
                    MetricType.DISTANCE_M -> onComplete(
                        weight,
                        null,
                        null,
                        distanceText.toDoubleOrNull(),
                        warmupNow,
                        rpeNow
                    )
                }
                if (warmupNow) {
                    reps = formalReps
                    isWarmup = false
                    weightEditedByUser = true
                    upgradeAdopted = false
                    val formalWeight = warmupBaseKg ?: initialWeight
                    warmupBaseKg = null
                    weightText = formalWeight?.let { trimNumber(it) } ?: ""
                } else {
                    effort = null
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
                allowNegative = target == PadTarget.WEIGHT,
                allowEmpty = target == PadTarget.WEIGHT,
                onCancel = { padTarget = null },
                onConfirm = { raw ->
                    when (target) {
                        PadTarget.WEIGHT -> {
                            val clamped = Invariants.clampWeightKg(raw.toDoubleOrNull())
                            applyWeight(clamped?.let(::trimNumber) ?: "")
                            weightEditedByUser = true
                            upgradeAdopted = false
                        }
                        PadTarget.REPS -> reps = (raw.toIntOrNull() ?: reps).coerceIn(1, 999)
                        PadTarget.DISTANCE -> distanceText = trimNumber(Invariants.clampDistanceMeters(raw.toDoubleOrNull()) ?: 0.0)
                        PadTarget.DURATION -> onSetIso(raw.toIntOrNull() ?: 0)
                    }
                    padTarget = null
                }
            )
        }
    }

    val sheetSolution = plateSolution
    if (plateSheetOpen && sheetSolution != null) {
        ModalBottomSheet(
            onDismissRequest = { plateSheetOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = FitColors.Black
        ) {
            Column(Modifier.fillMaxWidth().padding(FitDimens.ScreenPadding)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "装片明细",
                        style = MaterialTheme.typography.headlineMedium,
                        color = FitColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    GhostButton(text = "完成", modifier = Modifier.width(80.dp)) { plateSheetOpen = false }
                }
                Spacer(Modifier.height(FitDimens.GapMd))
                FitCard(background = FitColors.Surface) {
                    PlateDetailRow("目标总重", trimPlate(sheetSolution.totalWeightKg) + " kg")
                    Spacer(Modifier.height(10.dp))
                    Hairline()
                    Spacer(Modifier.height(10.dp))
                    PlateDetailRow("杆重", trimPlate(sheetSolution.barWeightKg) + " kg")
                    Spacer(Modifier.height(10.dp))
                    Hairline()
                    Spacer(Modifier.height(10.dp))
                    PlateDetailRow(
                        label = "每侧片",
                        value = if (sheetSolution.perSidePlates.isEmpty()) {
                            "空杆"
                        } else {
                            sheetSolution.perSidePlates.joinToString(" + ") { trimPlate(it) } + " kg"
                        }
                    )
                    Spacer(Modifier.height(10.dp))
                    Hairline()
                    Spacer(Modifier.height(10.dp))
                    PlateDetailRow("可装总重", trimPlate(sheetSolution.achievedWeightKg) + " kg")
                    Spacer(Modifier.height(10.dp))
                    Hairline()
                    Spacer(Modifier.height(10.dp))
                    PlateDetailRow(
                        label = if (sheetSolution.feasible) "差额" else "无法精确装片 · 差额",
                        value = trimPlate(abs(sheetSolution.remainderKg)) + " kg",
                        color = if (sheetSolution.feasible) FitColors.Success else FitColors.Danger
                    )
                }
                Spacer(Modifier.height(FitDimens.GapSm))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MicroLabel("可用片组", color = FitColors.TextTertiary)
                    Spacer(Modifier.weight(1f))
                    MicroLabel(
                        availablePlatesKg.sortedDescending().joinToString(" / ") { trimPlate(it) } + " kg",
                        color = FitColors.TextTertiary
                    )
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

/**
 * 末组 cue 呼吸边框：仅在本组真正显示时创建无限动画，
 * 且透明度只在绘制阶段读取（drawBehind），不会每帧重组文本与布局。
 */
@Composable
private fun FinalCuePulse(text: String) {
    val pulse = rememberInfiniteTransition(label = "finalCue")
    val alpha by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "finalCueAlpha"
    )
    val shape = RoundedCornerShape(FitDimens.SmallRadius)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawRoundRect(
                    color = FitColors.Signal,
                    alpha = alpha,
                    topLeft = Offset(stroke / 2f, stroke / 2f),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(FitDimens.SmallRadius.toPx()),
                    style = Stroke(width = stroke)
                )
            }
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = FitColors.Signal
        )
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
                .height(52.dp)
                .clip(RoundedCornerShape(FitDimens.ControlRadius))
                .background(FitColors.SurfaceHigh)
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
                .clip(RoundedCornerShape(FitDimens.ControlRadius))
                .background(FitColors.SurfaceHigh)
                .clickable(enabled = !running, onClick = onTap)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            MicroLabel(
                text = when {
                    reached -> "已达标 · " + targetSec + " 秒"
                    targetSec != null -> "目标 " + targetSec + " 秒"
                    else -> "等长计时"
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
        GhostButton(
            text = if (running) "暂停" else if (elapsedMs > 0L) "继续" else "计时",
            modifier = Modifier.width(84.dp),
            onClick = onToggle
        )
    }
    if (!running && elapsedMs > 0L) {
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("−5 秒", Modifier.weight(1f), onClick = onMinus)
            GhostButton("+5 秒", Modifier.weight(1f), onClick = onPlus)
            GhostButton("重置", Modifier.weight(1f), onClick = onReset)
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
                .height(52.dp)
                .clip(RoundedCornerShape(FitDimens.ControlRadius))
                .background(FitColors.SurfaceHigh)
                .clickable(onClick = onTap),
            contentAlignment = Alignment.Center
        ) {
            NumericText(text = distanceText.ifEmpty { "0" }, size = 26)
        }
        Spacer(Modifier.width(8.dp))
        StepButton("+5") { onPlus() }
    }
}

/** 标题行轻量热身开关（48dp 触控热区）。 */
@Composable
private fun PanelChip(text: String, active: Boolean, activeColor: Color, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(FitDimens.PillRadius)
    Box(
        modifier = Modifier
            .height(FitDimens.TapTarget)
            .clip(shape)
            .background(if (active) activeColor.copy(alpha = .15f) else Color.Transparent)
            .fitPressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = if (active) activeColor else FitColors.TextTertiary,
            maxLines = 1
        )
    }
}

/** 热身建议 chip：点一下直接填重量与次数。 */
@Composable
private fun SuggestionChip(
    text: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(FitDimens.SmallRadius)
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .background(if (active) FitColors.Signal.copy(alpha = 0.16f) else FitColors.SurfaceHigh)
            .fitPressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) FitColors.Signal else FitColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PlateDetailRow(label: String, value: String, color: Color = FitColors.TextPrimary) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MicroLabel(label, color = FitColors.TextSecondary)
        Spacer(Modifier.weight(1f))
        NumericText(text = value, size = 16, color = color)
    }
}

private fun effortColor(level: EffortLevel): Color = when (level) {
    EffortLevel.EASY -> FitColors.Success
    EffortLevel.MODERATE -> FitColors.Info
    EffortLevel.HARD -> FitColors.Signal
}

private fun plateSummary(solution: PlateSolution): String {
    val bar = trimPlate(solution.barWeightKg)
    if (!solution.feasible) {
        return "差额 " + trimPlate(abs(solution.remainderKg)) + "kg · 可装 " +
            trimPlate(solution.achievedWeightKg) + "kg"
    }
    if (solution.perSidePlates.isEmpty()) return "空杆 " + bar + "kg"
    return "杆 " + bar + " + " + solution.perSidePlates.joinToString(" + ") { trimPlate(it) } + " /侧"
}

private fun formatOneDecimal(value: Double): String = String.format(Locale.US, "%.1f", value)

private val PR_NUMBER_REGEX = Regex("[0-9]+(?:[.][0-9]+)?")

/** 取文本中最后一个数字：如 "历史最佳 e1RM 6.5kg" 中的 "1" 来自 e1RM，必须跳过。 */
internal fun parsePrNumber(text: String?): Double? {
    if (text == null) return null
    return PR_NUMBER_REGEX.findAll(text).lastOrNull()?.value?.toDoubleOrNull()
}

private fun trimPlate(value: Double): String {
    val rounded = Math.round(value * 100.0) / 100.0
    return if (abs(rounded - rounded.toLong().toDouble()) < 1e-9) rounded.toLong().toString() else rounded.toString()
}

private fun adjustWeight(
    current: String,
    delta: Double,
    min: Double = Invariants.MIN_WEIGHT_KG,
    max: Double = Invariants.MAX_WEIGHT_KG
): String {
    val value = current.toDoubleOrNull() ?: 0.0
    return trimNumber((snapToHalf(value + delta)).coerceIn(min, max))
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
