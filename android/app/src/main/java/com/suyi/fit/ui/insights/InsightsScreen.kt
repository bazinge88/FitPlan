package com.suyi.fit.ui.insights

import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suyi.fit.domain.ExerciseLibraryRow
import com.suyi.fit.domain.ExercisePrSummary
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.MuscleGroup
import com.suyi.fit.domain.MuscleGroupVolumeRow
import com.suyi.fit.platform.Haptics
import com.suyi.fit.ui.chart.ProgressionChart
import com.suyi.fit.ui.components.FitCard
import com.suyi.fit.ui.components.FitEmptyState
import com.suyi.fit.ui.components.FitIcon
import com.suyi.fit.ui.components.FitTopBar
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.IconAction
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.ScreenActiveEffect
import com.suyi.fit.ui.components.SectionHeader
import com.suyi.fit.ui.components.SegmentedControl
import com.suyi.fit.ui.components.StatTile
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens
import com.suyi.fit.ui.theme.numericStyle
import com.suyi.fit.ui.video.VideoAnalysisTarget
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

private const val SECTION_TRENDS = 0
private const val SECTION_EXERCISES = 1

/**
 * Fit 3.0 洞察页（收敛版）：
 * 通过顶部分段控制拆分为「趋势（周容量 + 部位分布）」与「动作（PR 墙 + 动作库）」，
 * 首屏只保留一个核心视图，消除重复指标与过多描边/Pill。
 */
@Composable
fun InsightsScreen(
    vm: InsightsViewModel,
    haptics: Haptics,
    onOpenVideo: (VideoAnalysisTarget) -> Unit,
    onOpenSettings: () -> Unit
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    ScreenActiveEffect(vm::setActive)
    var section by rememberSaveable { mutableIntStateOf(SECTION_TRENDS) }
    val filteredExercises = remember(ui.exercises, ui.searchQuery) {
        val q = ui.searchQuery.trim()
        if (q.isEmpty()) {
            ui.exercises
        } else {
            ui.exercises.filter { row ->
                row.name.contains(q, ignoreCase = true) ||
                    MuscleGroup.from(row.muscleGroup).label.contains(q, ignoreCase = true)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = FitDimens.ScreenPadding)) {
            FitTopBar(
                title = "洞察",
                largeTitle = true,
                actions = {
                    IconAction(
                        icon = FitIcon.SETTINGS,
                        contentDescription = "设置",
                        onClick = {
                            haptics.soft()
                            onOpenSettings()
                        },
                        background = FitColors.Surface,
                        tint = FitColors.TextPrimary
                    )
                }
            )
            if (ui.loading) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    MicroLabel("正在统计训练数据…")
                }
            } else {
                OverviewStats(trainedWeeks = ui.trainedWeeks, weekStreak = ui.weekStreak)
                Spacer(Modifier.height(FitDimens.GapSm))
                SegmentedControl(
                    options = listOf("趋势", "动作"),
                    selectedIndex = section,
                    onSelect = {
                        haptics.soft()
                        section = it
                    }
                )
                Spacer(Modifier.height(FitDimens.GapSm))

                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(FitDimens.GapMd)
                ) {
                    if (section == SECTION_TRENDS) {
                        item(key = "weekly-volume") {
                            WeeklyVolumeSection(
                                weeklyBars = ui.weeklyBars,
                                onSelect = haptics::tick
                            )
                        }
                        item(key = "muscle-dist") { MuscleDistributionSection(muscle = ui.muscle) }
                    } else {
                        item(key = "pr-wall") { PrWallSection(exercises = ui.exercises, haptics = haptics, vm = vm) }
                        item(key = "library-header") {
                            SectionHeader(title = "动作库")
                        }
                        item(key = "library-search") {
                            ExerciseSearchField(
                                query = ui.searchQuery,
                                onQueryChange = vm::updateSearch
                            )
                        }
                        if (filteredExercises.isEmpty()) {
                            item(key = "library-empty") {
                                FitEmptyState(
                                    title = if (ui.exercises.isEmpty()) "动作库为空" else "没有匹配的动作",
                                    subtitle = if (ui.exercises.isEmpty()) {
                                        "新建训练日并添加动作后会自动收录"
                                    } else {
                                        "换个关键词或部位试试"
                                    },
                                    icon = FitIcon.DUMBBELL
                                )
                            }
                        } else {
                            items(filteredExercises, key = { it.exerciseId }) { row ->
                                ExerciseLibraryCard(
                                    row = row,
                                    onClick = {
                                        haptics.soft()
                                        vm.openExerciseTrend(row)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        ui.message?.let { message ->
            LaunchedEffect(message) {
                kotlinx.coroutines.delay(2000L)
                vm.consumeMessage()
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(16.dp)
                    .clip(RoundedCornerShape(FitDimens.ControlRadius))
                    .background(FitColors.SurfaceHigh)
                    .clickable { vm.consumeMessage() }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(
                    text = message,
                    style = numericStyle(13, FontWeight.Medium),
                    color = FitColors.TextPrimary
                )
            }
        }
    }

    ui.trend?.let { trend ->
        InsightsTrendSheet(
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
private fun OverviewStats(trainedWeeks: Int, weekStreak: Int) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(FitDimens.GapSm)
    ) {
        StatTile(
            label = "累计训练",
            value = trainedWeeks.toString(),
            unit = "周",
            modifier = Modifier.weight(1f)
        )
        StatTile(
            label = "连续训练",
            value = weekStreak.toString(),
            unit = "周",
            modifier = Modifier.weight(1f),
            accent = if (weekStreak > 0) FitColors.Success else FitColors.TextPrimary
        )
    }
}

@Composable
private fun WeeklyVolumeSection(
    weeklyBars: List<WeeklyVolumeBar>,
    onSelect: () -> Unit
) {
    var selected by rememberSaveable(weeklyBars.lastOrNull()?.weekStart) { mutableIntStateOf(7) }
    val week = weeklyBars.getOrNull(selected) ?: return
    val (value, unit) = volumeValueUnit(week.volumeKg)
    FitCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("周容量", style = MaterialTheme.typography.titleLarge, color = FitColors.TextPrimary,
                modifier = Modifier.weight(1f))
            MicroLabel("近 8 周 · 点击柱形查看")
        }
        Spacer(Modifier.height(12.dp))
        NumericText("$value $unit", size = 30, color = FitColors.Signal)
        Spacer(Modifier.height(6.dp))
        val label = if (week.isCurrent) "本周" else "${week.label} 起"
        Text("$label  ·  ${week.sessions} 次训练  ·  ${week.sets} 组", color = FitColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(18.dp))
        val peak = weeklyBars.maxOf { it.volumeKg }.coerceAtLeast(1.0)
        Row(Modifier.fillMaxWidth()) {
            weeklyBars.forEachIndexed { index, bar ->
                val active = selected == index
                val tint = if (active) FitColors.Signal else FitColors.Info
                val fraction = (bar.volumeKg / peak).toFloat().coerceIn(0f, 1f)
                Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                    .selectable(active) {
                        selected = index
                        onSelect()
                    }
                    .semantics {
                        contentDescription = "${bar.weekStart}，${bar.sessions} 次，${bar.sets} 组，${bar.volumeKg} 千克"
                    }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth(.58f).height(116.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (active) tint.copy(alpha = .16f) else FitColors.SurfaceHigh), contentAlignment = Alignment.BottomCenter) {
                        if (fraction > 0) {
                            Box(Modifier.fillMaxWidth().fillMaxHeight(fraction.coerceAtLeast(.04f))
                                .clip(RoundedCornerShape(8.dp))
                                .background(Brush.verticalGradient(listOf(tint, tint.copy(alpha = .55f)))))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(bar.label, style = numericStyle(10), maxLines = 1,
                        color = if (active) tint else FitColors.TextTertiary)
                }
            }
        }
        if (weeklyBars.none { it.sessions > 0 }) {
            Spacer(Modifier.height(12.dp))
            MicroLabel("完成正式组并保存训练后即可查看趋势")
        }
    }
}

@Composable
private fun MuscleDistributionSection(muscle: List<MuscleGroupVolumeRow>) {
    Column(Modifier.fillMaxWidth()) {
        SectionHeader(title = "部位分布", subtitle = "近 30 天")
        Spacer(Modifier.height(FitDimens.GapXs))
        if (muscle.isEmpty()) {
            FitEmptyState(
                title = "还没有部位数据",
                subtitle = "完成正式组后按部位汇总",
                icon = FitIcon.DUMBBELL
            )
        } else {
            val maxSets = muscle.maxOfOrNull { it.sets }?.coerceAtLeast(1) ?: 1
            FitCard(Modifier.fillMaxWidth()) {
                muscle.forEachIndexed { index, row ->
                    if (index > 0) Spacer(Modifier.height(14.dp))
                    MuscleBarRow(
                        accent = when (index % 3) {
                            0 -> FitColors.Info
                            1 -> FitColors.Lavender
                            else -> FitColors.Success
                        },
                        label = MuscleGroup.from(row.muscleGroup).label,
                        sets = row.sets,
                        volumeKg = row.volumeKg,
                        fraction = (row.sets.toFloat() / maxSets.toFloat()).coerceIn(0.04f, 1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun MuscleBarRow(accent: Color, label: String, sets: Int, volumeKg: Double, fraction: Float) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = FitColors.TextPrimary,
                modifier = Modifier.weight(1f)
            )
            NumericText(
                text = sets.toString() + " 组 · " + formatNumber(volumeKg) + " kg",
                size = 12,
                color = FitColors.TextSecondary,
                weight = FontWeight.Medium
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(FitDimens.PillRadius))
                .background(FitColors.SurfaceHigh)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(FitDimens.PillRadius))
                    .background(accent)
            )
        }
    }
}

@Composable
private fun PrWallSection(exercises: List<ExerciseLibraryRow>, haptics: Haptics, vm: InsightsViewModel) {
    val top = remember(exercises) { prWallRows(exercises) }
    Column(Modifier.fillMaxWidth()) {
        SectionHeader(title = "个人最佳", subtitle = "前 5")
        Spacer(Modifier.height(FitDimens.GapXs))
        if (top.isEmpty()) {
            FitEmptyState(
                title = "还没有个人最佳记录",
                subtitle = "完成正式组后自动更新",
                icon = FitIcon.TROPHY
            )
        } else {
            FitCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = FitDimens.CardPadding, vertical = 6.dp)
            ) {
                top.forEachIndexed { index, row ->
                    if (index > 0) Hairline()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .clickable {
                                haptics.soft()
                                vm.openExerciseTrend(row)
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = row.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = FitColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(12.dp))
                        NumericText(
                            text = primaryRecord(row),
                            size = 15,
                            color = FitColors.Pr,
                            weight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExerciseSearchField(query: String, onQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        placeholder = { MicroLabel("搜索动作名称或部位…") },
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = FitColors.TextPrimary,
            fontFeatureSettings = "tnum"
        ),
        shape = RoundedCornerShape(FitDimens.ControlRadius),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = FitColors.Surface,
            unfocusedContainerColor = FitColors.Surface,
            focusedBorderColor = FitColors.Signal,
            unfocusedBorderColor = Color.Transparent,
            cursorColor = FitColors.Signal,
            focusedTextColor = FitColors.TextPrimary,
            unfocusedTextColor = FitColors.TextPrimary
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ExerciseLibraryCard(row: ExerciseLibraryRow, onClick: () -> Unit) {
    FitCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = row.name,
                style = MaterialTheme.typography.titleMedium,
                color = FitColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (row.totalWorkingSets > 0) primaryRecord(row) else "尚未训练",
                style = numericStyle(14, FontWeight.SemiBold),
                color = if (row.totalWorkingSets > 0) FitColors.TextPrimary else FitColors.TextTertiary,
                maxLines = 1
            )
        }
        Spacer(Modifier.height(4.dp))
        val subText = buildList {
            add(MuscleGroup.from(row.muscleGroup).label)
            if (row.totalWorkingSets > 0) {
                add(row.totalWorkingSets.toString() + " 组")
                add(lastTrainedText(row.lastTrainedAt))
            }
        }.joinToString(" · ")
        Text(
            text = subText,
            style = numericStyle(12, FontWeight.Normal),
            color = FitColors.TextTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InsightsTrendSheet(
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
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = trend.name,
                        style = MaterialTheme.typography.headlineMedium,
                        color = FitColors.TextPrimary,
                        maxLines = 1
                    )
                    Spacer(Modifier.height(2.dp))
                    MicroLabel("全部训练曲线")
                }
                IconAction(
                    icon = FitIcon.VIDEO,
                    contentDescription = "动作视频分析",
                    onClick = {
                        haptics.soft()
                        onOpenVideo()
                    }
                )
                IconAction(
                    icon = FitIcon.CLOSE,
                    contentDescription = "关闭",
                    onClick = {
                        haptics.soft()
                        onDismiss()
                    }
                )
            }
            trend.pr?.takeIf { it.totalSets > 0 }?.let { pr ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = prSummaryText(pr),
                    style = numericStyle(12, FontWeight.Medium),
                    color = FitColors.Pr
                )
            }
            Spacer(Modifier.height(12.dp))
            ProgressionChart(
                points = trend.points,
                metricType = trend.metric,
                haptics = haptics,
                chartHeight = 220
            )
            Spacer(Modifier.height(20.dp))
        }
    }
}

private fun prWallRows(exercises: List<ExerciseLibraryRow>): List<ExerciseLibraryRow> =
    exercises
        .asSequence()
        .filter { it.totalWorkingSets > 0 }
        .sortedWith(
            compareByDescending<ExerciseLibraryRow> { it.bestE1RmKg ?: Double.NEGATIVE_INFINITY }
                .thenByDescending { it.maxWeightKg ?: Double.NEGATIVE_INFINITY }
                .thenByDescending { it.maxDurationSec ?: 0 }
                .thenByDescending { it.maxDistanceMeters ?: 0.0 }
                .thenByDescending { it.totalWorkingSets }
        )
        .take(5)
        .toList()

private fun primaryRecord(row: ExerciseLibraryRow): String = when (row.metric) {
    MetricType.WEIGHT_REPS -> {
        val heaviest = row.maxWeightKg?.let { formatNumber(it) + " kg" }
        val e1rm = row.bestE1RmKg?.let { "e1RM " + formatNumber(it) + " kg" }
        heaviest ?: e1rm ?: "暂无记录"
    }
    MetricType.ISOMETRIC_SEC -> row.maxDurationSec?.let { it.toString() + " 秒" } ?: "暂无记录"
    MetricType.DISTANCE_M -> row.maxDistanceMeters?.let { formatNumber(it) + " 米" } ?: "暂无记录"
}

private fun prSummaryText(pr: ExercisePrSummary): String = buildString {
    append("累计 ")
    append(pr.totalSets)
    append(" 组")
    pr.maxWeightKg?.let { append(" · 最大 " + formatNumber(it) + "kg") }
    pr.bestE1RmKg?.let { append(" · e1RM " + formatNumber(it) + "kg") }
    pr.maxDurationSec?.let { append(" · 最长 " + it + "s") }
    pr.maxDistanceMeters?.let { append(" · 最远 " + formatNumber(it) + "m") }
}

private fun lastTrainedText(at: Long?): String {
    if (at == null) return "尚未训练"
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(date, LocalDate.now(zone))
    return when {
        days <= 0L -> "今天"
        days == 1L -> "昨天"
        days < 365L -> String.format(Locale.US, "%02d.%02d", date.monthValue, date.dayOfMonth)
        else -> String.format(Locale.US, "%d.%02d", date.year, date.monthValue)
    }
}

private fun volumeValueUnit(volumeKg: Double): Pair<String, String> =
    if (volumeKg >= 10000.0) {
        formatNumber(volumeKg / 1000.0) to "t"
    } else {
        formatNumber(volumeKg) to "kg"
    }

private fun formatNumber(value: Double): String {
    val rounded = (value * 10.0).roundToInt() / 10.0
    return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString() else rounded.toString()
}
