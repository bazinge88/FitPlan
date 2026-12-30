package com.suyi.fit

import com.suyi.fit.domain.BlockType
import com.suyi.fit.domain.Laterality
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.NextDayAdvisor
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.PlanSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NextDayAdvisorTest {

    private val now = 1_765_700_000_000L
    private val dayMs = 86_400_000L

    private fun slot() = PlanSlot(
        id = "s", code = "A1", exerciseId = "e", name = "动作",
        metric = MetricType.WEIGHT_REPS, laterality = Laterality.BILATERAL, unitSuffix = null,
        targetWeightKg = null, latestWeightKg = null, repsMin = 8, repsMax = 8,
        clusterPattern = null, intraRestSec = null, durationMin = null, durationMax = null,
        distanceMeters = null, cueText = null, finalCueText = null
    )

    private fun day(id: String, order: Int, withSlots: Boolean = true) = PlanDay(
        id = id, title = "Day $id", subtitle = "", sortOrder = order,
        blocks = if (withSlots) listOf(PlanBlock("b_$id", BlockType.STRAIGHT, 3, 3, 90, listOf(slot()))) else emptyList()
    )

    @Test
    fun picksNeverTrainedDayFirstBySortOrder() {
        val days = listOf(day("d1", 1), day("d2", 2), day("d3", 3))
        val suggestion = NextDayAdvisor.suggest(days, mapOf("d1" to now - dayMs, "d2" to now - 5 * dayMs), now)
        assertEquals("d3", suggestion!!.dayId)
        assertNull(suggestion.lastTrainedAt)
        assertTrue(suggestion.reason.contains("还没练过"))
    }

    @Test
    fun picksLeastRecentlyTrainedDayWithDayCount() {
        val days = listOf(day("d1", 1), day("d2", 2), day("d3", 3))
        val suggestion = NextDayAdvisor.suggest(
            days,
            mapOf("d1" to now - dayMs, "d2" to now - 5 * dayMs, "d3" to now - 2 * dayMs),
            now
        )!!
        assertEquals("d2", suggestion.dayId)
        assertEquals(5, suggestion.daysSince)
        assertTrue(suggestion.reason.contains("5"))
    }

    @Test
    fun ignoresEmptyDaysAndReturnsNullWhenNothingUsable() {
        val days = listOf(day("empty", 1, withSlots = false), day("d2", 2))
        assertEquals("d2", NextDayAdvisor.suggest(days, emptyMap(), now)!!.dayId)
        assertNull(NextDayAdvisor.suggest(listOf(day("empty", 1, withSlots = false)), emptyMap(), now))
        assertNull(NextDayAdvisor.suggest(emptyList(), emptyMap(), now))
    }
}
