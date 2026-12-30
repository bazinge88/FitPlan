package com.suyi.fit.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

/** 训练洞察纯函数：周起始、连续训练周、预计时长。 */
object TrainingInsights {

    fun weekStartDate(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun weekStartMs(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        weekStartDate(epochMs, zone).atStartOfDay(zone).toInstant().toEpochMilli()

    /** 以本周/上周为起点向前数连续有训练记录的周数。 */
    fun weekStreak(weekStarts: Collection<LocalDate>, today: LocalDate): Int {
        if (weekStarts.isEmpty()) return 0
        val weeks = weekStarts.toSet()
        val currentMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        var cursor = when {
            currentMonday in weeks -> currentMonday
            currentMonday.minusWeeks(1) in weeks -> currentMonday.minusWeeks(1)
            else -> return 0
        }
        var streak = 0
        while (cursor in weeks) {
            streak++
            cursor = cursor.minusWeeks(1)
        }
        return streak
    }

    /** 训练日预计时长（分钟）：按组数与组间休息保守估算，向下取 5 分钟档。 */
    fun estimateDurationMinutes(day: PlanDay): Int {
        var seconds = 0
        for (block in day.blocks) {
            val slots = block.slots.size.coerceAtLeast(1)
            seconds += block.roundsMin * (slots * 45 + block.restAfterRoundSec)
        }
        if (seconds <= 0) return 0
        val minutes = (seconds / 60.0).roundToInt()
        return ((minutes / 5) * 5).coerceAtLeast(5)
    }

    fun countSessionsSince(timestamps: List<Long>, fromMs: Long): Int =
        timestamps.count { it >= fromMs }
}
