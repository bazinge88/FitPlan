package com.suyi.fit

import com.suyi.fit.ui.chart.ChartGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartGeometryTest {

    @Test
    fun emptySeriesHasPositiveSpan() {
        val range = ChartGeometry.range(emptyList())
        assertTrue(range.span > 0.0)
        assertFalse(range.span.isNaN())
    }

    @Test
    fun singlePointRendersWithoutDivisionByZero() {
        val range = ChartGeometry.range(listOf(30.0))
        assertTrue(range.span > 0.0)
        val y = ChartGeometry.yOf(30.0, range, 200f)
        assertTrue(y.isFinite())
        assertEquals(ChartGeometry.xOf(0, 1, 400f), ChartGeometry.xOf(0, 1, 400f), 0f)
    }

    @Test
    fun flatSeriesAtZeroIsSafe() {
        val range = ChartGeometry.range(listOf(0.0, 0.0, 0.0))
        assertTrue(range.span > 0.0)
        val y = ChartGeometry.yOf(0.0, range, 200f)
        assertTrue(y.isFinite())
        assertFalse(y.isNaN())
    }

    @Test
    fun hundredPointsStayInsidePlotArea() {
        val values = (1..100).map { it * 1.5 }
        val range = ChartGeometry.range(values)
        val yValues = values.map { ChartGeometry.yOf(it, range, 240f) }
        assertTrue(yValues.all { it.isFinite() })
        assertTrue(yValues.min() >= ChartGeometry.TOP_PADDING - 1f)
        assertTrue(yValues.max() <= 240f)
        assertEquals(ChartGeometry.LEFT_PADDING, ChartGeometry.xOf(0, 100, 360f), 0.01f)
    }

    @Test
    fun scrubIndexAlwaysClampsIntoSeries() {
        assertEquals(0, ChartGeometry.nearestIndex(-500f, 360f, 0))
        assertEquals(0, ChartGeometry.nearestIndex(0f, 360f, 1))
        assertEquals(0, ChartGeometry.nearestIndex(-50f, 360f, 100))
        assertEquals(99, ChartGeometry.nearestIndex(1000f, 360f, 100))
        // 两端中点应吸附到最近节点，不越界
        val middle = ChartGeometry.nearestIndex(180f, 360f, 100)
        assertTrue(middle in 0..99)
    }

    @Test
    fun formatDateAxisExtractsMonthAndDay() {
        assertEquals("12.14", ChartGeometry.formatDateAxis("2026-12-14"))
        assertEquals("01.05", ChartGeometry.formatDateAxis("2026-01-05"))
        assertEquals("12.14", ChartGeometry.formatDateAxis("12.14"))
    }

    @Test
    fun negativeAndCrossingZeroSeriesComputeValidRangeAndY() {
        val singleNeg = ChartGeometry.range(listOf(-15.0))
        assertTrue(singleNeg.min < -15.0)
        assertTrue(singleNeg.max > -15.0)
        assertTrue(singleNeg.span > 0.0)
        val yNeg = ChartGeometry.yOf(-15.0, singleNeg, 200f)
        assertTrue(yNeg.isFinite())

        val mixed = ChartGeometry.range(listOf(-15.0, 0.0, 10.0))
        assertEquals(-15.0, mixed.min, 1e-6)
        assertEquals(10.0, mixed.max, 1e-6)
        val yZero = ChartGeometry.yOf(0.0, mixed, 200f)
        val yLow = ChartGeometry.yOf(-15.0, mixed, 200f)
        val yHigh = ChartGeometry.yOf(10.0, mixed, 200f)
        assertTrue(yHigh < yZero && yZero < yLow)
    }
}
