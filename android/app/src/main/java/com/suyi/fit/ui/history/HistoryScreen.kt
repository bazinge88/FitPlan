package com.suyi.fit.ui.history

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.domain.CalendarDay
import com.suyi.fit.domain.ExerciseLibraryRow
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.SessionTimelineRow
import com.suyi.fit.platform.Haptics
import com.suyi.fit.ui.chart.ProgressionChart
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.StatusPill
import com.suyi.fit.ui.components.StepButton
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.numericStyle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

@Composable
fun HistoryScreen(vm: HistoryViewModel, haptics: Haptics) {
    val ui by vm.state.collectAsStateWithLifecycle()
    var pendingDeleteSession by remember { mutableStateOf<SessionTimelineRow?>(null) }

    val mdExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        uri?.let(vm::exportMarkdownTo)
    }

    val visible = remember(ui.timeline, ui.selectedDay) {
        ui.selectedDay?.let { day ->
            ui.timeline.filter { it.localDateKey() == day }
        } ?: ui.timeline
    }

    val filteredExercises = remember(ui.exercises, ui.searchQuery) {
        val q = ui.searchQuery.trim()
        if (q.isEmpty()) ui.exercises else ui.exercises.filter { it.name.contains(q, ignoreCase = true) }
    }

    Box(Modifier.fillMaxSize().background(FitColors.Black)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "历史 / 曲线",
                    style = androidx.compose.material3.MaterialTheme.typography.displayLarge,
                    color = FitColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                GhostButton(
                    text = "导出 MD",
                    modifier = Modifier.width(88.dp),
                    onClick = { mdExportLauncher.launch("fit-log-" + LocalDate.now() + ".md") }
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SubTabChip("训练日志", ui.subTab == HistorySubTab.LOGS, Modifier.weight(1f)) {
                    vm.selectSubTab(HistorySubTab.LOGS)
                }
                SubTabChip("动作 / PR", ui.subTab == HistorySubTab.EXERCISES, Modifier.weight(1f)) {
                    vm.selectSubTab(HistorySubTab.EXERCISES)
                }
            }
            Spacer(Modifier.height(12.dp))

            if (ui.subTab == HistorySubTab.LOGS) {
                MonthCalendar(
                    monthLabel = ui.month.year.toString() + "." + ui.month.monthValue.toString().padStart(2, '0'),
                    month = ui.month,
                    days = ui.calendar,
                    selectedDay = ui.selectedDay,
                    onPrev = { vm.shiftMonth(-1) },
                    onNext = { vm.shiftMonth(1) },
                    onSelect = vm::selectDay
                )
                Spacer(Modifier.height(8.dp))
                MonthlySummaryStrip(days = ui.calendar)
                Spacer(Modifier.height(10.dp))
                Hairline()
                Spacer(Modifier.height(10.dp))

                if (visible.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(140.dp), contentAlignment = Alignment.Center) {
                        MicroLabel(if (ui.selectedDay == null) "还没有训练记录" else "这一天没有训练")
                    }
                } else {
                    LazyColumn(Modifier.weight(1f)) {
                        items(visible, key = { it.id }) { session ->
                            SessionCard(
                                session = session,
                                expanded = ui.expandedSessionId == session.id,
                                sets = if (ui.expandedSessionId == session.id) ui.expandedSets else emptyList(),
                                onToggle = { vm.toggleSession(session.id) },
                                onEdit = vm::startEdit,
                                onTrend = vm::openTrend,
                                onRequestDelete = { pendingDeleteSession = session }
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        item { Spacer(Modifier.height(16.dp)) }
                    }
                }
            } else {
                OutlinedTextField(
                    value = ui.searchQuery,
                    onValueChange = vm::updateSearch,
                    singleLine = true,
                    placeholder = { MicroLabel("按动作名称检索…") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                if (filteredExercises.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                        MicroLabel("没有匹配的动作")
                    }
                } else {
                    LazyColumn(Modifier.weight(1f)) {
                        items(filteredExercises, key = { it.exerciseId }) { row ->
                            ExercisePrCard(row = row, onClick = { vm.openExerciseTrend(row) })
                            Spacer(Modifier.height(8.dp))
                        }
                        item { Spacer(Modifier.height(16.dp)) }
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
                    .padding(16.dp)
                    .background(FitColors.SurfaceHigh, RoundedCornerShape(2.dp))
                    .clickable { vm.consumeMessage() }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(message, style = numericStyle(13), color = FitColors.TextPrimary)
            }
        }
    }

    pendingDeleteSession?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSession = null },
            containerColor = FitColors.SurfaceHigh,
            title = { Text("删除这次训练？", color = FitColors.TextPrimary) },
            text = {
                Text(
                    text = "${target.dayTitle}（${target.localDateKey()}，${target.setCount} 组）将被永久移除。",
                    color = FitColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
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
            onDelete = { vm.deleteSet(set) }
        )
    }

    ui.trend?.let { trend ->
        ModalBottomSheetTrend(trend = trend, haptics = haptics, onDismiss = vm::closeTrend)
    }
}

@Composable
private fun SubTabChip(label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(40.dp)
            .background(if (active) FitColors.Signal else FitColors.Surface, RoundedCornerShape(2.dp))
            .border(1.dp, if (active) FitColors.Signal else FitColors.Hairline, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = numericStyle(13),
            color = if (active) FitColors.Black else FitColors.TextSecondary
        )
    }
}

@Composable
private fun MonthlySummaryStrip(days: List<CalendarDay>) {
    val sessions = days.sumOf { it.sessionCount }
    val sets = days.sumOf { it.setCount }
    val volume = days.sumOf { it.volumeKg }
    val volumeLabel = if (volume >= 1000.0) {
        ((volume / 100.0).roundToInt() / 10.0).toString() + " 吨"
    } else {
        volume.roundToInt().toString() + " kg"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(FitColors.Surface, RoundedCornerShape(2.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MicroLabel("本月", color = FitColors.Signal)
        Spacer(Modifier.width(10.dp))
        NumericText(text = "$sessions 练 · $sets 组 · $volumeLabel", size = 13, color = FitColors.TextPrimary)
    }
}

@Composable
private fun ExercisePrCard(row: ExerciseLibraryRow, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(FitColors.Surface, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = row.name,
                style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                color = FitColors.TextPrimary
            )
            Spacer(Modifier.height(2.dp))
            val lat = if (row.laterality == Laterality.UNILATERAL) "单侧 · " else ""
            val setsText = if (row.totalWorkingSets > 0) "累计 ${row.totalWorkingSets} 组" else "暂无记录"
            val dateText = row.lastTrainedAt?.let {
                " · 最近 " + Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate()
                    .toString().substring(5).replace('-', '.')
            } ?: ""
            MicroLabel(lat + setsText + dateText, color = FitColors.TextSecondary)
        }
        Column(horizontalAlignment = Alignment.End) {
            val primaryPr = when (row.metric) {
                MetricType.WEIGHT_REPS -> row.maxWeightKg?.let { formatNumber(it) + " kg" } ?: "—"
                MetricType.ISOMETRIC_SEC -> row.maxDurationSec?.let { "${it} s" } ?: "—"
                MetricType.DISTANCE_M -> row.maxWeightKg?.let { formatNumber(it) + " kg" }
                    ?: row.maxDistanceMeters?.let { formatNumber(it) + " m" } ?: "—"
            }
            NumericText(
                text = primaryPr,
                size = 16,
                color = if (row.totalWorkingSets > 0) FitColors.Signal else FitColors.TextSecondary
            )
            val subPr = when (row.metric) {
                MetricType.WEIGHT_REPS -> row.bestE1RmKg?.let { "e1RM " + formatNumber(it) + "kg" }
                MetricType.DISTANCE_M -> row.maxDistanceMeters?.let { "最远 " + formatNumber(it) + "m" }
                MetricType.ISOMETRIC_SEC -> row.maxWeightKg?.takeIf { it > 0.0 }?.let { "附加 " + formatNumber(it) + "kg" }
            }
            if (subPr != null) {
                MicroLabel(subPr, color = FitColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun MonthCalendar(
    monthLabel: String,
    month: java.time.YearMonth,
    days: List<CalendarDay>,
    selectedDay: String?,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSelect: (String) -> Unit
) {
    val byDay = remember(days) { days.associateBy { it.day } }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NumericText(text = monthLabel, size = 14, color = FitColors.TextSecondary)
            Spacer(Modifier.weight(1f))
            GhostButton(text = "‹", modifier = Modifier.width(44.dp), onClick = onPrev)
            Spacer(Modifier.width(6.dp))
            GhostButton(text = "›", modifier = Modifier.width(44.dp), onClick = onNext)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            listOf("一", "二", "三", "四", "五", "六", "日").forEach { label ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    MicroLabel(label, color = FitColors.TextSecondary)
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
                    Box(Modifier.weight(1f).height(44.dp), contentAlignment = Alignment.Center) {
                        if (dayNumber in 1..length) {
                            val key = month.atDay(dayNumber).toString()
                            val entry = byDay[key]
                            val selected = key == selectedDay
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .size(40.dp)
                                    .border(
                                        1.dp,
                                        if (selected) FitColors.Signal else androidx.compose.ui.graphics.Color.Transparent,
                                        RoundedCornerShape(2.dp)
                                    )
                                    .clickable(enabled = entry != null) { onSelect(key) }
                            ) {
                                NumericText(
                                    text = dayNumber.toString(),
                                    size = 13,
                                    color = when {
                                        selected -> FitColors.Signal
                                        entry != null -> FitColors.TextPrimary
                                        else -> FitColors.TextSecondary
                                    },
                                    weight = androidx.compose.ui.text.font.FontWeight.Normal
                                )
                                Spacer(Modifier.height(2.dp))
                                Canvas(Modifier.size(4.dp)) {
                                    if (entry != null) {
                                        drawCircle(color = FitColors.Signal)
                                    }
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
private fun SessionCard(
    session: SessionTimelineRow,
    expanded: Boolean,
    sets: List<LoggedSetEntity>,
    onToggle: () -> Unit,
    onEdit: (LoggedSetEntity) -> Unit,
    onTrend: (LoggedSetEntity) -> Unit,
    onRequestDelete: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(FitColors.Surface, RoundedCornerShape(2.dp))
            .clickable(onClick = onToggle)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                NumericText(
                    text = session.localDateKey().let { it.substring(5).replace('-', '.') },
                    size = 12,
                    color = FitColors.TextSecondary
                )
                Text(
                    text = session.dayTitle,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    color = FitColors.TextPrimary
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                NumericText(text = session.setCount.toString() + " 组", size = 14)
                MicroLabel("容量 " + formatVolume(session.volumeKg) + " kg")
            }
        }
        Spacer(Modifier.height(4.dp))
        MicroLabel(durationLabel(session) + " · " + (if (expanded) "收起" else "展开逐组"))

        if (expanded) {
            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(8.dp))
            sets.forEach { set ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (set.isWarmup) {
                                StatusPill("热身", FitColors.Success)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = set.blockLabelSnapshot + " · " + set.exerciseNameSnapshot,
                                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                                color = if (set.isWarmup) FitColors.TextSecondary else FitColors.TextPrimary
                            )
                        }
                        MicroLabel(setDetail(set))
                    }
                    MicroLabel("改", color = FitColors.Signal, modifier = Modifier
                        .clickable { onEdit(set) }
                        .padding(horizontal = 10.dp, vertical = 8.dp))
                    MicroLabel("曲线", color = FitColors.TextSecondary, modifier = Modifier
                        .clickable { onTrend(set) }
                        .padding(vertical = 8.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                MicroLabel(
                    text = "删除本次训练",
                    color = FitColors.Danger,
                    modifier = Modifier
                        .clickable(onClick = onRequestDelete)
                        .padding(vertical = 6.dp, horizontal = 4.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetEditSheet(
    set: LoggedSetEntity,
    onDismiss: () -> Unit,
    onSave: (Double?, Int?, Int?, Double?, Boolean) -> Unit,
    onDelete: () -> Unit
) {
    var weight by remember(set.id) { mutableStateOf(set.actualWeightKg) }
    var reps by remember(set.id) { mutableStateOf(set.actualReps) }
    var duration by remember(set.id) { mutableStateOf(set.actualDurationSec) }
    var distance by remember(set.id) { mutableStateOf(set.actualDistanceMeters) }
    var isWarmup by remember(set.id) { mutableStateOf(set.isWarmup) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FitColors.Black
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text(
                text = "修正记录",
                style = androidx.compose.material3.MaterialTheme.typography.headlineMedium,
                color = FitColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            MicroLabel(set.exerciseNameSnapshot + " · R" + set.roundIndex)
            Spacer(Modifier.height(16.dp))

            StepperRow(
                label = "负重 kg",
                value = weight?.let { formatNumber(it) } ?: "待填",
                onMinus = { weight = ((weight ?: 0.0) - 2.5).coerceAtLeast(0.0) },
                onPlus = { weight = ((weight ?: 0.0) + 2.5).coerceAtMost(1000.0) }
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

            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MicroLabel("标记为热身组（不计容量与 PR）")
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .border(1.dp, if (isWarmup) FitColors.Success else FitColors.Hairline, RoundedCornerShape(2.dp))
                        .background(
                            if (isWarmup) FitColors.Success.copy(alpha = 0.14f) else Color.Transparent,
                            RoundedCornerShape(2.dp)
                        )
                        .clickable { isWarmup = !isWarmup }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    MicroLabel(if (isWarmup) "热身组 ✓" else "正式组", color = if (isWarmup) FitColors.Success else FitColors.TextSecondary)
                }
            }

            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton(text = "删除该组", modifier = Modifier.weight(1f), onClick = onDelete)
                Box(
                    Modifier
                        .weight(1f)
                        .height(48.dp)
                        .background(FitColors.Signal, RoundedCornerShape(2.dp))
                        .clickable { onSave(weight, reps, duration, distance, isWarmup) },
                    contentAlignment = Alignment.Center
                ) {
                    Text("保存", style = numericStyle(15), color = FitColors.Black)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModalBottomSheetTrend(trend: TrendUi, haptics: Haptics, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FitColors.Black
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text(
                text = trend.name,
                style = androidx.compose.material3.MaterialTheme.typography.headlineMedium,
                color = FitColors.TextPrimary
            )
            trend.pr?.takeIf { it.totalSets > 0 }?.let { pr ->
                Spacer(Modifier.height(6.dp))
                val summary = buildString {
                    append("累计 ${pr.totalSets} 组")
                    pr.maxWeightKg?.let { append(" · 最大 ${formatNumber(it)}kg") }
                    pr.bestE1RmKg?.let { append(" · e1RM ${formatNumber(it)}kg") }
                    pr.maxDurationSec?.let { append(" · 最长 ${it}s") }
                    pr.maxDistanceMeters?.let { append(" · 最远 ${formatNumber(it)}m") }
                }
                MicroLabel(summary, color = FitColors.Signal)
            }
            Spacer(Modifier.height(12.dp))
            ProgressionChart(
                points = trend.points,
                metricType = trend.metric,
                haptics = haptics,
                chartHeight = 220
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun StepperRow(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MicroLabel(label)
        Spacer(Modifier.weight(1f))
        StepButton("−") { onMinus() }
        Spacer(Modifier.width(8.dp))
        NumericText(text = value, size = 18, modifier = Modifier.width(72.dp), align = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.width(8.dp))
        StepButton("+") { onPlus() }
    }
}

private fun SessionTimelineRow.localDateKey(): String =
    Instant.ofEpochMilli(startedAt).atZone(ZoneId.systemDefault()).toLocalDate().toString()

private fun durationLabel(session: SessionTimelineRow): String {
    val finished = session.finishedAt ?: return "未记录时长"
    val minutes = ((finished - session.startedAt) / 60000L).coerceAtLeast(0L)
    return if (minutes >= 60) (minutes / 60) .toString() + " 小时 " + (minutes % 60) + " 分" else minutes.toString() + " 分钟"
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

private fun formatVolume(value: Double): String = (value).roundToInt().toString()

private fun formatNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else ((value * 10).roundToInt() / 10.0).toString()
