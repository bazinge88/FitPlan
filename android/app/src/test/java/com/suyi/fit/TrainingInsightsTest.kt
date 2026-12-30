package com.suyi.fit

import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.PlanSlot
import com.suyi.fit.domain.TrainingInsights
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrainingInsightsTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun epoch(date: LocalDate): Long =
        date.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun weekStartIsMondayInLocalZone() {
        assertEquals(LocalDate.of(2026, 12, 14), TrainingInsights.weekStartDate(epoch(LocalDate.of(2026, 12, 16)), zone))
        assertEquals(LocalDate.of(2026, 12, 14), TrainingInsights.weekStartDate(epoch(LocalDate.of(2026, 12, 20)), zone))
        assertEquals(LocalDate.of(2026, 12, 14), TrainingInsights.weekStartDate(epoch(LocalDate.of(2026, 12, 14)), zone))
        assertEquals(LocalDate.of(2026, 12, 14), TrainingInsights.weekStartDate(epoch(LocalDate.of(2026, 12, 15)), zone))
    }

    @Test
    fun weekStreakCountsConsecutiveWeeksIncludingLastWeek() {
        val today = LocalDate.of(2026, 12, 16)
        val thisMonday = LocalDate.of(2026, 12, 14)
        assertEquals(3, TrainingInsights.weekStreak(listOf(thisMonday, thisMonday.minusWeeks(1), thisMonday.minusWeeks(2)), today))
        assertEquals(1, TrainingInsights.weekStreak(listOf(thisMonday.minusWeeks(1)), today))
        assertEquals(0, TrainingInsights.weekStreak(listOf(thisMonday.minusWeeks(2)), today))
        assertEquals(0, TrainingInsights.weekStreak(emptyList(), today))
        assertEquals(2, TrainingInsights.weekStreak(listOf(thisMonday, thisMonday.minusWeeks(1), thisMonday.minusWeeks(3)), today))
    }

    @Test
    fun estimateDurationIsPositiveAndRoundedToFiveMinutes() {
        val slot = PlanSlot(
            id = "s", code = "A1", exerciseId = "e", name = "动作",
            metric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL, unitSuffix = null,
            targetWeightKg = null, latestWeightKg = null, repsMin = 8, repsMax = 8,
            clusterPattern = null, intraRestSec = null, durationMin = null, durationMax = null,
            distanceMeters = null, cueText = null, finalCueText = null
        )
        val block = PlanBlock("b", BlockType.STRAIGHT, 3, 3, 90, listOf(slot, slot))
        val day = PlanDay("d", "Day", "", 1, listOf(block))
        val minutes = TrainingInsights.estimateDurationMinutes(day)
        assertTrue(minutes >= 5)
        assertEquals(0, minutes % 5)
        assertEquals(0, TrainingInsights.estimateDurationMinutes(PlanDay("e", "Empty", "", 1, emptyList())))
    }
}
