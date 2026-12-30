package com.suyi.fit.ui.chart

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 曲线几何：把坐标映射从绘制代码里剥离成纯函数，便于对
 * 0 / 1 / 2 / 100 条数据做边界测试（严禁 NaN 与除零）。
 */
object ChartGeometry {

    const val LEFT_PADDING = 46f
    const val RIGHT_PADDING = 12f
    const val TOP_PADDING = 14f

    data class Range(val min: Double, val max: Double) {
        /** 跨度恒为正，单点/全平数据也不会除零。 */
        val span: Double get() = (max - min).takeIf { it > 1e-9 } ?: 1.0
    }

    fun range(values: List<Double>): Range {
        if (values.isEmpty()) return Range(0.0, 1.0)
        var maxValue = values.max()
        var minValue = values.min()
        if (maxValue == minValue) {
            val padding = if (abs(maxValue) < 1e-6) 1.0 else abs(maxValue) * 0.1
            maxValue += padding
            minValue = if (minValue >= 0.0) (minValue - padding).coerceAtLeast(0.0) else minValue - padding
        }
        if (maxValue == minValue) maxValue = minValue + 1.0
        return Range(minValue, maxValue)
    }

    fun plotWidth(width: Float): Float = (width - LEFT_PADDING - RIGHT_PADDING).coerceAtLeast(1f)

    fun xOf(index: Int, count: Int, width: Float): Float {
        if (count <= 1) return LEFT_PADDING + plotWidth(width) / 2f
        val ratio = index.coerceIn(0, count - 1).toFloat() / (count - 1).toFloat()
        return LEFT_PADDING + plotWidth(width) * ratio
    }

    fun yOf(value: Double, range: Range, height: Float, topPadding: Float = TOP_PADDING): Float {
        val plotHeight = (height - topPadding - BOTTOM_PADDING).coerceAtLeast(1f)
        val ratio = ((value - range.min) / range.span).toFloat().coerceIn(0f, 1f)
        return topPadding + plotHeight * (1f - ratio)
    }

    fun nearestIndex(x: Float, width: Float, count: Int): Int {
        if (count <= 1) return 0
        val ratio = ((x - LEFT_PADDING) / plotWidth(width)).coerceIn(0f, 1f)
        return (ratio * (count - 1)).roundToInt().coerceIn(0, count - 1)
    }

    fun formatDateAxis(isoDate: String): String {
        val parts = isoDate.split('-')
        return if (parts.size == 3 && parts[1].isNotEmpty() && parts[2].isNotEmpty()) {
            parts[1] + "." + parts[2]
        } else {
            isoDate.takeLast(5)
        }
    }

    const val BOTTOM_PADDING = 26f
}
