package com.suyi.fit.ui.history

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.domain.CalendarDay
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.SessionTimelineRow
import com.suyi.fit.domain.rpeLabel
import com.suyi.fit.platform.Haptics
import com.suyi.fit.ui.chart.ProgressionChart
import com.suyi.fit.ui.components.FitCard
import com.suyi.fit.ui.components.FitEmptyState
import com.suyi.fit.ui.components.FitIcon
import com.suyi.fit.ui.components.FitTopBar
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.IconAction
import com.suyi.fit.ui.components.ScreenActiveEffect
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.SegmentedControl
import com.suyi.fit.ui.components.SignalButton
import com.suyi.fit.ui.components.StepButton
import com.suyi.fit.ui.components.fitPressScale
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens
import com.suyi.fit.ui.theme.numericStyle
import com.suyi.fit.ui.video.VideoAnalysisTarget
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.roundToInt

@Composable
fun HistoryScreen(
    vm: HistoryViewModel,
    haptics: Haptics,
    onOpenVideo: (VideoAnalysisTarget) -> Unit
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    ScreenActiveEffect(vm::setActive)
    var pendingDeleteSession by remember { mutableStateOf<SessionTimelineRow?>(null) }
    val today = remember { LocalDate.now() }

    val mdExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        uri?.let(vm::exportMarkdownTo)
    }

    val visible = remember(ui.timeline, ui.selectedDay) {
        ui.selectedDay?.let { day -> ui.timeline.filter { it.localDateKey() == day } } ?: ui.timeline
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = FitDimens.ScreenPadding)) {
            FitTopBar(
                title = "记录",
                largeTitle = true,
                actions = {
                    Box(
                        modifier = Modifier
                            .height(FitDimens.TapTarget)
                            .clip(RoundedCornerShape(FitDimens.ControlRadius))
                            .clickable {
                                haptics.tick()
                                mdExportLauncher.launch("fit-log-" + today + ".md")
                            }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "导出",
                            style = MaterialTheme.typography.labelLarge,
                            color = FitColors.TextSecondary
                        )
                    }
                }
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(FitDimens.GapSm)
            ) {
                item(key = "heat-calendar") {
                    HeatCalendar(
                        month = ui.month,
                        days = ui.calendar,
                        selectedDay = ui.selectedDay,
                        today = today,
                        onPrev = {
                            haptics.tick()
                            vm.shiftMonth(-1L)
                        },
                        onNext = {
                            haptics.tick()
                            vm.shiftMonth(1L)
                        },
                        onSelect = { key ->
                            haptics.tick()
                            vm.selectDay(key)
                        }
                    )
                }
                item(key = "month-summary") {
                    MonthlyStatsRow(days = ui.calendar)
                }
                ui.selectedDay?.let { selectedDay ->
                    item(key = "day-filter") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "已筛选 " + formatDayKey(selectedDay),
                                style = MaterialTheme.typography.bodySmall,
                                color = FitColors.TextSecondary
                            )
                            Spacer(Modifier.weight(1f))
                            Box(
                                modifier = Modifier
                                    .height(FitDimens.TapTarget)
                                    .clip(RoundedCornerShape(FitDimens.PillRadius))
                                    .clickable {
                                        haptics.soft()
                                        vm.selectDay(selectedDay)
                                    }
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "清除",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = FitColors.Signal
                                )
                            }
                        }
                    }
                }
                if (visible.isEmpty()) {
                    item(key = "empty") {
                        FitEmptyState(
                            title = when {
                                ui.loading -> "正在读取记录"
                                ui.selectedDay != null -> "这一天没有训练"
                                else -> "本月还没有训练记录"
                            },
                            subtitle = if (ui.loading) null else "完成一次训练后，这里会出现记录与明细",
                            icon = FitIcon.HISTORY
                        )
                    }
                } else {
                    items(visible, key = { it.id }) { session ->
                        SessionCard(
                            session = session,
                            expanded = ui.expandedSessionId == session.id,
                            sets = if (ui.expandedSessionId == session.id) ui.expandedSets else emptyList(),
                            onToggle = {
                                haptics.soft()
                                vm.toggleSession(session.id)
                            },
                            onEdit = { set ->
                                haptics.soft()
                                vm.startEdit(set)
                            },
                            onTrend = { set ->
                                haptics.tick()
                                vm.openTrend(set)
                            },
                            onToggleExcluded = { vm.setExcluded(session.id, !session.excludedFromStats) },
                            onRequestDelete = { pendingDeleteSession = session }
                        )
                    }
                }
            }
        }

        ui.message?.let { message ->
            LaunchedEffect(message) {
                kotlinx.coroutines.delay(2400L)
                vm.consumeMessage()
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(FitDimens.GapMd)
                    .clip(RoundedCornerShape(FitDimens.ControlRadius))
                    .background(FitColors.SurfaceHigh)
                    .clickable { vm.consumeMessage() }
                    .padding(horizontal = FitDimens.GapMd, vertical = FitDimens.GapSm)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(FitColors.Signal))
                    Spacer(Modifier.width(FitDimens.GapSm))
                    Text(message, style = MaterialTheme.typography.bodyMedium, color = FitColors.TextPrimary)
                }
            }
        }
    }

    pendingDeleteSession?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSession = null },
            containerColor = FitColors.SurfaceHigh,
            shape = RoundedCornerShape(FitDimens.CardRadius),
            title = {
                Text(
                    text = "删除这次训练？",
                    style = MaterialTheme.typography.titleLarge,
                    color = FitColors.TextPrimary
                )
            },
            text = {
                Text(
                    text = target.dayTitle + "（" + formatDayKey(target.localDateKey()) + " · " + target.setCount + " 组）将被永久移除。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FitColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    haptics.confirm()
                    vm.deleteSession(target.id)
                    pendingDeleteSession = null
                }) { Text("删除", color = FitColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSession = null }) {
                    Text("取消", color = FitColors.TextSecondary)
                }
            }
        )
    }

    ui.editingSet?.let { set ->
        SetEditSheet(
            set = set,
            onDismiss = vm::cancelEdit,
            onSave = vm::saveEdit,
            onOpenVideo = {
                vm.cancelEdit()
                onOpenVideo(
                    VideoAnalysisTarget(
                        exerciseId = set.exerciseId,
                        exerciseName = set.exerciseNameSnapshot,
                        sessionId = set.sessionId,
                        loggedSetId = set.id
                    )
                )
            },
            onDelete = {
                haptics.soft()
                vm.deleteSet(set)
            }
        )
    }

    ui.trend?.let { trend ->
        ModalBottomSheetTrend(
            trend = trend,
            haptics = haptics,
            onOpenVideo = {
                vm.closeTrend()
                onOpenVideo(VideoAnalysisTarget(trend.exerciseId, trend.name))
            },
            onDismiss = vm::closeTrend
        )
    }
}

@Composable
private fun HeatCalendar(
    month: YearMonth,
    days: List<CalendarDay>,
    selectedDay: String?,
    today: LocalDate,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSelect: (String) -> Unit
) {
    val byDay = remember(days) { days.associateBy { it.day } }
    val maxVolume = remember(days) { days.maxOfOrNull { it.volumeKg } ?: 0.0 }
    val trainingDays = remember(days) { days.count { it.sessionCount > 0 } }
    val shape = RoundedCornerShape(FitDimens.SmallRadius)

    FitCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                NumericText(text = formatMonth(month), size = 17, color = FitColors.TextPrimary)
                Spacer(Modifier.height(2.dp))
                MicroLabel(
                    text = if (trainingDays == 0) "本月暂无训练" else trainingDays.toString() + " 天训练",
                    color = FitColors.TextTertiary
                )
            }
            IconAction(FitIcon.CHEVRON_LEFT, "上个月", onPrev)
            IconAction(FitIcon.CHEVRON_RIGHT, "下个月", onNext)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth()) {
            WEEKDAY_LABELS.forEach { label ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    MicroLabel(label.substring(1), color = FitColors.TextTertiary)
                }
            }
        }
        Spacer(Modifier.height(4.dp))

        val leading = month.atDay(1).dayOfWeek.value - 1
        val length = month.lengthOfMonth()
        val rows = ((leading + length) + 6) / 7
        repeat(rows) { row ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { column ->
                    val dayNumber = row * 7 + column - leading + 1
                    Box(
                        Modifier.weight(1f).padding(2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (dayNumber in 1..length) {
                            val date = month.atDay(dayNumber)
                            val key = date.toString()
                            val entry = byDay[key]
                            val selected = key == selectedDay
                            val isToday = date == today
                            val volumeKg = entry?.volumeKg ?: 0.0
                            val ratio = if (entry != null && maxVolume > 0.0) {
                                (volumeKg / maxVolume).toFloat().coerceIn(0f, 1f)
                            } else 0f
                            val cellBackground = when {
                                selected -> FitColors.Signal
                                entry == null -> Color.Transparent
                                volumeKg <= 0.0 -> FitColors.Signal.copy(alpha = 0.16f)
                                else -> FitColors.Signal.copy(alpha = 0.14f + 0.16f * ratio)
                            }
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(shape)
                                    .background(cellBackground)
                                    .then(
                                        if (selected) Modifier.border(1.5.dp, FitColors.Signal, shape)
                                        else Modifier
                                    )
                                    .clickable(enabled = entry != null) { onSelect(key) },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    NumericText(
                                        text = dayNumber.toString(),
                                        size = 13,
                                        color = when {
                                            selected -> FitColors.Ink
                                            entry != null -> FitColors.TextPrimary
                                            isToday -> FitColors.Signal
                                            else -> FitColors.TextTertiary
                                        },
                                        weight = FontWeight.Medium
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Box(
                                        Modifier
                                            .size(3.dp)
                                            .clip(CircleShape)
                                            .background(if (selected) FitColors.Ink else if (isToday) FitColors.Signal else Color.Transparent)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthlyStatsRow(days: List<CalendarDay>) {
    val sessions = remember(days) { days.sumOf { it.sessionCount } }
    val sets = remember(days) { days.sumOf { it.setCount } }
    val volume = remember(days) { days.sumOf { it.volumeKg } }
    val volumeValue: String
    val volumeUnit: String
    if (volume >= 1000.0) {
        volumeValue = formatNumber(volume / 1000.0)
        volumeUnit = "吨"
    } else {
        volumeValue = volume.roundToInt().toString()
        volumeUnit = "kg"
    }
    FitCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = FitDimens.CardPadding, vertical = 12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MonthMetricItem(label = "训练", value = "$sessions 次", accent = FitColors.Info, modifier = Modifier.weight(1f))
            MonthMetricItem(label = "组数", value = "$sets 组", accent = FitColors.Lavender, modifier = Modifier.weight(1f))
            MonthMetricItem(
                label = "容量",
                value = "$volumeValue $volumeUnit",
                accent = FitColors.Signal,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun MonthMetricItem(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    accent: Color = FitColors.TextPrimary
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = FitColors.TextTertiary)
        Spacer(Modifier.height(2.dp))
        NumericText(text = value, size = 15, color = accent, weight = FontWeight.SemiBold)
    }
}

@Composable
private fun SessionCard(
    session: SessionTimelineRow,
    expanded: Boolean,
    sets: List<LoggedSetEntity>,
    onToggle: () -> Unit,
    onEdit: (LoggedSetEntity) -> Unit,
    onTrend: (LoggedSetEntity) -> Unit,
    onToggleExcluded: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val date = remember(session.startedAt) { session.localDate() }
    FitCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onToggle,
        background = if (expanded) FitColors.SurfaceHigh else FitColors.Surface
    ) {
        Text(
            text = formatDate(date) + " " + weekdayLabel(date) + " · " + durationLabel(session) +
                when {
                    session.setCount == 0 -> " · 仅热身，不计统计"
                    session.excludedFromStats -> " · 未计入统计与 AI"
                    else -> ""
                },
            style = MaterialTheme.typography.bodySmall,
            color = FitColors.TextSecondary
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = session.dayTitle,
                style = MaterialTheme.typography.titleMedium,
                color = FitColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(FitDimens.GapSm))
            Text(
                text = session.setCount.toString() + " 组 · " + formatVolumeShort(session.volumeKg),
                style = numericStyle(13, FontWeight.Medium),
                color = FitColors.TextSecondary,
                maxLines = 1
            )
            Spacer(Modifier.width(8.dp))
            FitIcon(if (expanded) FitIcon.CHEVRON_DOWN else FitIcon.CHEVRON_RIGHT,
                tint = FitColors.TextTertiary, size = 16.dp)
        }

        if (expanded) {
            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(6.dp))
            if (sets.isEmpty()) {
                MicroLabel("正在读取逐组明细…", color = FitColors.TextTertiary)
            } else {
                sets.forEach { set ->
                    SetRow(set = set, onEdit = onEdit, onTrend = onTrend)
                }
            }
            Spacer(Modifier.height(2.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (session.setCount > 0) {
                    TextButton(onClick = onToggleExcluded) {
                        Text(if (session.excludedFromStats) "恢复计入统计" else "标为测试并排除", color = FitColors.Signal)
                    }
                }
                Box(
                    Modifier
                        .height(FitDimens.TapTarget)
                        .clip(RoundedCornerShape(FitDimens.PillRadius))
                        .clickable(onClick = onRequestDelete)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "删除本次训练",
                        style = MaterialTheme.typography.labelLarge,
                        color = FitColors.Danger
                    )
                }
            }
        }
    }
}

@Composable
private fun SetRow(set: LoggedSetEntity, onEdit: (LoggedSetEntity) -> Unit, onTrend: (LoggedSetEntity) -> Unit) {
    val tags = buildList {
        if (set.isWarmup) add("热身")
        if (set.isClusterSet) add("群聚")
        set.rpe?.let { rpe -> add(rpeLabel(rpe) + " RPE " + rpe) }
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = set.blockLabelSnapshot + " · " + set.exerciseNameSnapshot,
                style = MaterialTheme.typography.bodyMedium,
                color = if (set.isWarmup) FitColors.TextSecondary else FitColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = setDetail(set),
                    style = numericStyle(12, FontWeight.Normal),
                    color = FitColors.TextSecondary
                )
                if (tags.isNotEmpty()) {
                    Text(
                        text = " · " + tags.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = set.rpe?.let { rpeColor(it) } ?: FitColors.TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        IconAction(
            icon = FitIcon.EDIT,
            contentDescription = "修正这一组",
            onClick = { onEdit(set) },
            tint = FitColors.Signal
        )
        IconAction(
            icon = FitIcon.TREND,
            contentDescription = "查看动作曲线",
            onClick = { onTrend(set) }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetEditSheet(
    set: LoggedSetEntity,
    onDismiss: () -> Unit,
    onSave: (Double?, Int?, Int?, Double?, Boolean) -> Unit,
    onOpenVideo: () -> Unit,
    onDelete: () -> Unit
) {
    var weight by remember(set.id) { mutableStateOf(set.actualWeightKg) }
    var reps by remember(set.id) { mutableStateOf(set.actualReps) }
    var duration by remember(set.id) { mutableStateOf(set.actualDurationSec) }
    var distance by remember(set.id) { mutableStateOf(set.actualDistanceMeters) }
    var isWarmup by remember(set.id) { mutableStateOf(set.isWarmup) }

    val metaLine = buildList {
        add(set.exerciseNameSnapshot)
        add("R" + set.roundIndex)
        add(metricLabel(set.primaryMetricSnapshot))
        if (set.isClusterSet) add("群聚")
        set.rpe?.let { rpe -> add(rpeLabel(rpe) + " RPE " + rpe) }
    }.joinToString(" · ")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FitColors.Black
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FitDimens.ScreenPadding)
                .padding(bottom = 28.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "修正记录",
                        style = MaterialTheme.typography.headlineMedium,
                        color = FitColors.TextPrimary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = FitColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconAction(FitIcon.VIDEO, "动作视频分析", onOpenVideo)
                IconAction(FitIcon.CLOSE, "关闭", onDismiss)
            }
            Spacer(Modifier.height(FitDimens.GapMd))
            FitCard(background = FitColors.Surface, contentPadding = PaddingValues(FitDimens.CardPadding)) {
                StepperRow(
                    label = "负重 kg",
                    value = weight?.let { formatNumber(it) } ?: "待填",
                    onMinus = { weight = ((weight ?: 0.0) - 2.5).coerceAtLeast(Invariants.MIN_WEIGHT_KG) },
                    onPlus = { weight = ((weight ?: 0.0) + 2.5).coerceAtMost(Invariants.MAX_WEIGHT_KG) },
                    onToggleSign = {
                        weight = weight?.let { if (it == 0.0) 0.0 else -it }
                    }
                )
                when (set.primaryMetricSnapshot) {
                    MetricType.WEIGHT_REPS -> StepperRow(
                        label = "次数",
                        value = (reps ?: 0).toString(),
                        onMinus = { reps = ((reps ?: 1) - 1).coerceAtLeast(1) },
                        onPlus = { reps = ((reps ?: 0) + 1).coerceAtMost(999) }
                    )
                    MetricType.ISOMETRIC_SEC -> StepperRow(
                        label = "保持秒数",
                        value = (duration ?: 0).toString(),
                        onMinus = { duration = ((duration ?: 1) - 5).coerceAtLeast(1) },
                        onPlus = { duration = ((duration ?: 0) + 5).coerceAtMost(3600) }
                    )
                    MetricType.DISTANCE_M -> StepperRow(
                        label = "距离 米",
                        value = distance?.let { formatNumber(it) } ?: "0",
                        onMinus = { distance = ((distance ?: 0.0) - 5.0).coerceAtLeast(0.5) },
                        onPlus = { distance = ((distance ?: 0.0) + 5.0).coerceAtMost(10000.0) }
                    )
                }
            }
            Spacer(Modifier.height(FitDimens.GapMd))
            SegmentedControl(
                options = listOf("正式组", "热身组"),
                selectedIndex = if (isWarmup) 1 else 0,
                onSelect = { isWarmup = it == 1 }
            )
            Spacer(Modifier.height(FitDimens.GapLg))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FitDimens.GapSm)
            ) {
                DangerGhostButton(
                    text = "删除该组",
                    modifier = Modifier.weight(1f),
                    onClick = onDelete
                )
                SignalButton(
                    text = "保存",
                    modifier = Modifier.weight(1f),
                    onClick = { onSave(weight, reps, duration, distance, isWarmup) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModalBottomSheetTrend(
    trend: TrendUi,
    haptics: Haptics,
    onOpenVideo: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FitColors.Black
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FitDimens.ScreenPadding)
                .padding(bottom = 28.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = trend.name,
                        style = MaterialTheme.typography.headlineMedium,
                        color = FitColors.TextPrimary,
                        maxLines = 2
                    )
                    Spacer(Modifier.height(2.dp))
                    MicroLabel(metricLabel(trend.metric) + " · 历史趋势", color = FitColors.TextSecondary)
                }
                IconAction(FitIcon.VIDEO, "动作视频分析", onOpenVideo)
                IconAction(FitIcon.CLOSE, "关闭", onDismiss)
            }
            trend.pr?.takeIf { it.totalSets > 0 }?.let { pr ->
                Spacer(Modifier.height(FitDimens.GapXs))
                val highlights: List<String> = buildList {
                    add("累计 " + pr.totalSets + " 组")
                    pr.maxWeightKg?.let { add("最大 " + formatNumber(it) + "kg") }
                    pr.bestE1RmKg?.let { add("e1RM " + formatNumber(it) + "kg") }
                    pr.maxDurationSec?.let { add("最长 " + it + "s") }
                    pr.maxDistanceMeters?.let { add("最远 " + formatNumber(it) + "m") }
                }
                Text(
                    text = highlights.joinToString(" · "),
                    style = numericStyle(12, FontWeight.Medium),
                    color = FitColors.Pr
                )
            }
            Spacer(Modifier.height(FitDimens.GapSm))
            FitCard(background = FitColors.Surface, contentPadding = PaddingValues(12.dp)) {
                ProgressionChart(
                    points = trend.points,
                    metricType = trend.metric,
                    haptics = haptics,
                    chartHeight = 220
                )
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun StepperRow(
    label: String,
    value: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    onToggleSign: (() -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MicroLabel(label)
        Spacer(Modifier.weight(1f))
        if (onToggleSign != null) {
            StepButton("±") { onToggleSign() }
            Spacer(Modifier.width(6.dp))
        }
        StepButton("−") { onMinus() }
        Spacer(Modifier.width(8.dp))
        NumericText(
            text = value,
            size = 18,
            modifier = Modifier.width(72.dp),
            align = TextAlign.Center
        )
        Spacer(Modifier.width(8.dp))
        StepButton("+") { onPlus() }
    }
}

@Composable
private fun DangerGhostButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(FitDimens.ControlRadius)
    Box(
        modifier = modifier
            .height(FitDimens.TapTarget)
            .clip(shape)
            .background(FitColors.Danger.copy(alpha = 0.12f))
            .fitPressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = FitColors.Danger)
    }
}

private val WEEKDAY_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

private fun SessionTimelineRow.localDate(): LocalDate =
    Instant.ofEpochMilli(startedAt).atZone(ZoneId.systemDefault()).toLocalDate()

private fun SessionTimelineRow.localDateKey(): String = localDate().toString()

private fun weekdayLabel(date: LocalDate): String = WEEKDAY_LABELS[date.dayOfWeek.value - 1]

private fun formatMonth(month: YearMonth): String =
    month.year.toString() + "." + month.monthValue.toString().padStart(2, '0')

private fun formatDayKey(key: String): String =
    if (key.length >= 10) key.substring(5, 7) + "." + key.substring(8, 10) else key

private fun formatDate(date: LocalDate): String =
    date.monthValue.toString().padStart(2, '0') + "." + date.dayOfMonth.toString().padStart(2, '0')

private fun metricLabel(metric: MetricType): String = when (metric) {
    MetricType.WEIGHT_REPS -> "重量 × 次数"
    MetricType.ISOMETRIC_SEC -> "等长保持"
    MetricType.DISTANCE_M -> "距离"
}

private fun rpeColor(rpe: Int): Color = when {
    rpe <= 7 -> FitColors.Success
    rpe <= 8 -> FitColors.Info
    else -> FitColors.Signal
}

private fun durationLabel(session: SessionTimelineRow): String {
    val finished = session.finishedAt ?: return "未记录时长"
    val minutes = ((finished - session.startedAt) / 60000L).coerceAtLeast(0L)
    return when {
        minutes >= 60 -> (minutes / 60).toString() + " 小时 " + (minutes % 60) + " 分"
        minutes <= 0 -> "不足 1 分钟"
        else -> minutes.toString() + " 分钟"
    }
}

private fun setDetail(set: LoggedSetEntity): String = when (set.primaryMetricSnapshot) {
    MetricType.WEIGHT_REPS -> {
        val weight = set.actualWeightKg?.let { formatNumber(it) + "kg" } ?: "自重"
        weight + " × " + (set.clusterSplitsDone ?: set.actualReps?.toString().orEmpty())
    }
    MetricType.ISOMETRIC_SEC -> (set.actualDurationSec ?: 0).toString() + " 秒" +
        (set.actualWeightKg?.let { " · " + formatNumber(it) + "kg" } ?: "")
    MetricType.DISTANCE_M -> (set.actualDistanceMeters?.let { formatNumber(it) } ?: "0") + " 米" +
        (set.actualWeightKg?.let { " · " + formatNumber(it) + "kg" } ?: "")
}

private fun formatVolumeShort(volumeKg: Double): String =
    if (volumeKg >= 1000.0) formatNumber(volumeKg / 1000.0) + " 吨"
    else volumeKg.roundToInt().toString() + " kg"

private fun formatNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString()
    else ((value * 10).roundToInt() / 10.0).toString()
