package com.suyi.fit

import com.suyi.fit.domain.WarmupPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WarmupPlannerTest {

    @Test
    fun plansThreeAscendingSteps() {
        val plan = WarmupPlanner.plan(100.0)
        assertEquals(3, plan.size)
        assertEquals(listOf(40.0, 60.0, 80.0), plan.map { it.weightKg })
        assertEquals(listOf(10, 6, 3), plan.map { it.reps })
        assertEquals(listOf(40, 60, 80), plan.map { it.percent })
    }

    @Test
    fun snapsToHalfKgAndSkipsDuplicates() {
        val plan = WarmupPlanner.plan(10.0)
        assertEquals(listOf(4.0, 6.0, 8.0), plan.map { it.weightKg })
        assertTrue(plan.all { it.weightKg < 10.0 })
    }

    @Test
    fun zeroOrTinyWeightIsSafe() {
        assertTrue(WarmupPlanner.plan(0.0).isEmpty())
        assertTrue(WarmupPlanner.plan(-5.0).isEmpty())
        val tiny = WarmupPlanner.plan(1.0)
        assertTrue(tiny.all { it.weightKg < 1.0 && it.weightKg > 0.0 })
    }
}
