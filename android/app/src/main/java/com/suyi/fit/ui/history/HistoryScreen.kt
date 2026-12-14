package com.suyi.fit.ui.history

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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suyi.fit.data.entity.LoggedSetEntity
import com.suyi.fit.domain.CalendarDay
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.SessionTimelineRow
import com.suyi.fit.platform.Haptics
import com.suyi.fit.ui.chart.ProgressionChart
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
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

    val visible = remember(ui.timeline, ui.selectedDay) {
        ui.selectedDay?.let { day ->
            ui.timeline.filter { it.localDateKey() == day }
        } ?: ui.timeline
    }

    Box(Modifier.fillMaxSize().background(FitColors.Black)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        Text(
            text = "历史 / 曲线",
            style = androidx.compose.material3.MaterialTheme.typography.displayLarge,
            color = FitColors.TextPrimary
        )
        Spacer(Modifier.height(12.dp))
        MonthCalendar(
            monthLabel = ui.month.year.toString() + "." + ui.month.monthValue.toString().padStart(2, '0'),
            month = ui.month,
            days = ui.calendar,
            selectedDay = ui.selectedDay,
            onPrev = { vm.shiftMonth(-1) },
            onNext = { vm.shiftMonth(1) },
            onSelect = vm::selectDay
        )
        Spacer(Modifier.height(12.dp))
        Hairline()
        Spacer(Modifier.height(12.dp))

        if (visible.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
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
                        onTrend = vm::openTrend
                    )
                    Spacer(Modifier.height(8.dp))
                }
                item { Spacer(Modifier.height(16.dp)) }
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
    onTrend: (LoggedSetEntity) -> Unit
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
                        Text(
                            text = set.blockLabelSnapshot + " · " + set.exerciseNameSnapshot,
                            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                            color = FitColors.TextPrimary
                        )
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
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetEditSheet(
    set: LoggedSetEntity,
    onDismiss: () -> Unit,
    onSave: (Double?, Int?, Int?, Double?) -> Unit,
    onDelete: () -> Unit
) {
    var weight by remember(set.id) { mutableStateOf(set.actualWeightKg) }
    var reps by remember(set.id) { mutableStateOf(set.actualReps) }
    var duration by remember(set.id) { mutableStateOf(set.actualDurationSec) }
    var distance by remember(set.id) { mutableStateOf(set.actualDistanceMeters) }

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

            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton(text = "删除该组", modifier = Modifier.weight(1f), onClick = onDelete)
                Box(
                    Modifier
                        .weight(1f)
                        .height(48.dp)
                        .background(FitColors.Signal, RoundedCornerShape(2.dp))
                        .clickable { onSave(weight, reps, duration, distance) },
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
