package com.suyi.fit.ui.workout

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suyi.fit.R
import com.suyi.fit.ui.theme.numericStyle
import com.suyi.fit.data.FitnessSettings
import com.suyi.fit.domain.DaySuggestion
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.TrainingInsights
import com.suyi.fit.ui.components.FitCard
import com.suyi.fit.ui.components.FitEmptyState
import com.suyi.fit.ui.components.FitIcon
import com.suyi.fit.ui.components.IconAction
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.ProgressRing
import com.suyi.fit.ui.components.SectionHeader
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToLong

/**
 * 今日首页：大标题 + 本周目标环 + 今日建议主 CTA + 极简训练日列表。
 * 纯展示层：所有数据来自 WorkoutUiState，所有动作回传 TodayScreen。
 */
@Composable
internal fun TodayHome(
    days: List<PlanDay>,
    settings: FitnessSettings,
    suggestion: DaySuggestion?,
    weekSessions: Int,
    weekVolumeKg: Double,
    weekStreak: Int,
    lastTrainedByDay: Map<String, Long>,
    nowMs: Long,
    onStart: (String) -> Unit,
    onEdit: (String) -> Unit,
    onAddDay: () -> Unit,
    onOpenAi: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val today = Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault()).toLocalDate()
    val recommended = days.firstOrNull { it.id == suggestion?.dayId }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = FitDimens.ScreenPadding, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item("today") {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("今日训练", style = MaterialTheme.typography.headlineMedium, color = FitColors.TextPrimary,
                    fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                Text("${today.monthValue}月${today.dayOfMonth}日  ${weekdayLabel(today.dayOfWeek)}",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = FitColors.TextSecondary)
                IconAction(FitIcon.SPARK, "AI 训练助手", onOpenAi, background = FitColors.Surface,
                    tint = FitColors.Signal)
                Spacer(Modifier.width(6.dp))
                IconAction(FitIcon.SETTINGS, "设置", onOpenSettings, background = FitColors.Surface,
                    tint = FitColors.TextPrimary)
            }
        }
        if (recommended != null) {
            item("suggestion") {
                SuggestionCard(recommended) { onStart(recommended.id) }
            }
        }
        item("week") {
            WeekGoalCard(weekSessions, settings.weeklyGoal, weekVolumeKg, weekStreak)
        }
        item("plans") {
            SectionHeader("训练计划", trailing = {
                Row(Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onAddDay)
                    .heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FitIcon(FitIcon.PLUS, tint = FitColors.Signal, size = 16.dp)
                    Spacer(Modifier.width(4.dp))
                    Text("新建", style = MaterialTheme.typography.labelLarge, color = FitColors.Signal)
                }
            })
        }
        if (days.isEmpty()) {
            item { FitEmptyState("还没有训练日", subtitle = "新建一个训练日，把动作加进来") }
        }
        itemsIndexed(days, key = { _, day -> "day-${day.id}" }) { index, day ->
            DayCard(
                index, day, lastTrainedByDay[day.id], nowMs,
                onStart = { if (day.totalSlots > 0) onStart(day.id) else onEdit(day.id) },
                onEdit = { onEdit(day.id) }
            )
        }
    }
}

@Composable
private fun WeekGoalCard(weekSessions: Int, weeklyGoal: Int, weekVolumeKg: Double, weekStreak: Int) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(FitDimens.CardRadius))
            .background(FitColors.Surface).padding(horizontal = 8.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        WeekMetric("本周目标", "$weekSessions / $weeklyGoal", FitColors.Signal) {
            ProgressRing(weekSessions.toFloat() / weeklyGoal.coerceAtLeast(1), Modifier.size(15.dp),
                trackColor = FitColors.Signal.copy(alpha = .3f), strokeWidth = 3.dp)
        }
        WeekMetric("容量 " + volumeUnitLabel(weekVolumeKg), formatVolumeValue(weekVolumeKg), FitColors.Info) {
            FitIcon(FitIcon.DUMBBELL, tint = FitColors.Info, size = 17.dp)
        }
        WeekMetric("连续训练", "$weekStreak 周", FitColors.Lavender) {
            FitIcon(FitIcon.FLAME, tint = FitColors.Lavender, size = 17.dp)
        }
    }
}

@Composable
private fun RowScope.WeekMetric(label: String, value: String, color: Color, icon: @Composable () -> Unit) {
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            icon()
            Spacer(Modifier.width(5.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = FitColors.TextSecondary)
        }
        Spacer(Modifier.height(7.dp))
        NumericText(value, size = 21, color = color, weight = FontWeight.Bold)
    }
}

@Composable
private fun SuggestionCard(day: PlanDay, onStart: () -> Unit) {
    val minutes = remember(day) { TrainingInsights.estimateDurationMinutes(day) }
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
            .background(Brush.linearGradient(listOf(Color(0xFFE3F1C8), FitColors.Signal, Color(0xFFBAD98E))))
            .drawBehind {
                val center = Offset(size.width * .76f, size.height * .46f)
                drawCircle(Brush.radialGradient(
                    listOf(Color(0x40445531), Color.Transparent), center.copy(y = size.height * .67f),
                    radius = size.width * .26f), radius = size.width * .26f, center = center.copy(y = size.height * .67f))
                repeat(5) {
                    drawCircle(Color.White.copy(alpha = .34f), size.width * (.17f + .048f * it),
                        center, style = Stroke(.8.dp.toPx()))
                }
            }
    ) {
        Image(painterResource(R.drawable.dumbbell), contentDescription = null,
            modifier = Modifier.align(Alignment.CenterEnd).offset(x = 15.dp)
                .widthIn(max = 415.dp).fillMaxWidth(.58f))
        Column(Modifier.fillMaxWidth(.56f).padding(start = 20.dp, top = 20.dp, bottom = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FitIcon(FitIcon.TREND, tint = FitColors.Ink, size = 18.dp)
                Spacer(Modifier.width(5.dp))
                Text("今日推荐", style = MaterialTheme.typography.labelLarge, color = FitColors.Ink)
            }
            Spacer(Modifier.height(10.dp))
            Text(day.title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black,
                color = FitColors.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text("${day.totalSlots} 动作 · 约 $minutes 分", style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF37452C))
            Spacer(Modifier.height(22.dp))
            Row(Modifier.clip(CircleShape).background(FitColors.Ink)
                .clickable(role = Role.Button, onClick = onStart)
                .heightIn(min = 56.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                FitIcon(FitIcon.PLAY, tint = FitColors.Signal, size = 20.dp)
                Spacer(Modifier.width(6.dp))
                Text("开始训练", maxLines = 1, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color.White)
            }
        }
    }
}

@Composable
private fun DayCard(
    index: Int,
    day: PlanDay,
    lastTrainedAt: Long?,
    nowMs: Long,
    onStart: () -> Unit,
    onEdit: () -> Unit
) {
    val accent = when (index % 4) {
        0 -> FitColors.Signal
        1 -> FitColors.Info
        2 -> FitColors.Lavender
        else -> FitColors.Success
    }
    val meta = remember(day, lastTrainedAt, nowMs) {
        if (day.totalSlots == 0) "添加动作后即可开始" else buildList {
            add("${day.totalSlots} 个动作")
            add("约 ${TrainingInsights.estimateDurationMinutes(day)} 分钟")
            lastTrainedAt?.let { add(lastTrainedLabel(it, nowMs)) }
        }.joinToString(" · ")
    }
    FitCard(onClick = onStart, contentPadding = PaddingValues(start = 14.dp, end = 6.dp, top = 14.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(15.dp)).background(accent.copy(alpha = .11f)),
                contentAlignment = Alignment.Center) {
                Text((index + 1).toString().padStart(2, '0'), style = numericStyle(21, FontWeight.Black),
                    fontStyle = FontStyle.Italic, color = accent)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(day.title, style = MaterialTheme.typography.titleLarge, color = FitColors.TextPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (day.subtitle.isNotBlank()) {
                    Text(day.subtitle, style = MaterialTheme.typography.bodySmall, color = FitColors.TextSecondary,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(4.dp))
                Text(meta, style = MaterialTheme.typography.bodySmall, color = FitColors.TextTertiary)
            }
            IconAction(FitIcon.EDIT, "编辑计划 " + day.title, onEdit)
        }
    }
}

private fun weekdayLabel(day: DayOfWeek): String = when (day) {
    DayOfWeek.MONDAY -> "周一"
    DayOfWeek.TUESDAY -> "周二"
    DayOfWeek.WEDNESDAY -> "周三"
    DayOfWeek.THURSDAY -> "周四"
    DayOfWeek.FRIDAY -> "周五"
    DayOfWeek.SATURDAY -> "周六"
    DayOfWeek.SUNDAY -> "周日"
}

/** 上次训练相对今天的自然日文案。 */
private fun lastTrainedLabel(lastAt: Long, nowMs: Long): String {
    val zone = ZoneId.systemDefault()
    val lastDate = Instant.ofEpochMilli(lastAt).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(lastDate, today)
    return when {
        days <= 0L -> "今天练过"
        days == 1L -> "昨天"
        days < 7L -> days.toString() + " 天前"
        else -> lastDate.monthValue.toString() + "月" + lastDate.dayOfMonth + "日"
    }
}

/** 容量数值：1 万以下按 kg 整数，1 万以上折算成吨（保留 1 位小数）。 */
internal fun formatVolumeValue(volumeKg: Double): String {
    val safe = volumeKg.coerceAtLeast(0.0)
    return if (safe >= 10_000.0) {
        val tenths = (safe / 1000.0 * 10.0).roundToLong()
        if (tenths % 10L == 0L) (tenths / 10L).toString() + ".0" else (tenths / 10L).toString() + "." + (tenths % 10L)
    } else {
        safe.roundToLong().toString()
    }
}

internal fun volumeUnitLabel(volumeKg: Double): String = if (volumeKg >= 10_000.0) "t" else "kg"
