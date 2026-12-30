package com.suyi.fit

import com.suyi.fit.domain.PlateMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateMathTest {

    @Test
    fun solvesStandardBarbellLoadExactly() {
        val solution = PlateMath.solve(100.0)
        assertEquals(20.0, solution.barWeightKg, 1e-6)
        assertEquals(listOf(25.0, 15.0), solution.perSidePlates)
        assertEquals(100.0, solution.achievedWeightKg, 1e-6)
        assertEquals(0.0, solution.remainderKg, 1e-6)
        assertTrue(solution.feasible)
        assertEquals("25 + 15 /侧", PlateMath.describe(solution))
    }

    @Test
    fun emptyBarAndBelowBarAreHandled() {
        val emptyBar = PlateMath.solve(20.0)
        assertTrue(emptyBar.isEmptyBar)
        assertTrue(emptyBar.perSidePlates.isEmpty())
        assertEquals("空杆", PlateMath.describe(emptyBar))

        val below = PlateMath.solve(15.0)
        assertFalse(below.feasible)
        assertTrue(below.perSidePlates.isEmpty())
        assertTrue(PlateMath.describe(below).contains("低于空杆"))
    }

    @Test
    fun unavailablePlatesReportRemainderInsteadOfLying() {
        val solution = PlateMath.solve(101.0)
        assertFalse(solution.feasible)
        assertEquals(100.0, solution.achievedWeightKg, 1e-6)
        assertEquals(1.0, solution.remainderKg, 1e-6)
    }

    @Test
    fun respectsCustomPlatesAndDedupesUnsortedInput() {
        val solution = PlateMath.solve(60.0, barWeightKg = 20.0, availablePlatesKg = listOf(20.0, 20.0, 25.0))
        assertEquals(listOf(20.0), solution.perSidePlates)
        assertEquals(60.0, solution.achievedWeightKg, 1e-6)
        assertTrue(solution.feasible)
    }

    @Test
    fun supportsQuarterPlateAndHalfKgTargets() {
        val solution = PlateMath.solve(62.5, barWeightKg = 20.0)
        assertEquals(listOf(20.0, 1.25), solution.perSidePlates)
        assertEquals(62.5, solution.achievedWeightKg, 1e-6)
        assertTrue(solution.feasible)
    }
}
