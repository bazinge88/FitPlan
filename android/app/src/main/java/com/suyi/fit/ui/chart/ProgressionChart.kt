package com.suyi.fit.ui.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suyi.fit.domain.ChartMetric
import com.suyi.fit.domain.ExerciseTelemetryPoint
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.defaultChartMetrics
import com.suyi.fit.domain.valueFor
import com.suyi.fit.platform.Haptics
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.numericStyle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class ChartPoint(
    val date: String,
    val value: Double,
    val brief: String
)

/**
 * 零第三方依赖的渐进超负荷曲线。
 * 纯 Canvas 自绘：折线 + 底部渐变 + PR 虚线 + 等宽刻度；
 * 单指横向拖动触发触觉探针，吸附最近节点，吸附状态完全局部化。
 */
@Composable
fun ProgressionChart(
    points: List<ExerciseTelemetryPoint>,
    metricType: MetricType,
    haptics: Haptics,
    modifier: Modifier = Modifier,
    initialMetric: ChartMetric? = null,
    showRangeFilter: Boolean = true,
    chartHeight: Int = 200
) {
    val metrics = remember(metricType) { metricType.defaultChartMetrics() }
    var selectedMetric by remember(metricType) { mutableStateOf(initialMetric ?: metrics.first()) }
    var rangeMonths by remember { mutableIntStateOf(0) }

    val now = remember { System.currentTimeMillis() }
    val filtered = remember(points, rangeMonths) {
        if (rangeMonths == 0) points else points.filter {
            val millis = parseDateMillis(it.sessionDate) ?: return@filter true
            millis >= now - rangeMonths * 30L * 24L * 3600L * 1000L
        }
    }
    val series = remember(filtered, selectedMetric) {
        filtered.mapNotNull { point ->
            val value = point.valueFor(selectedMetric) ?: return@mapNotNull null
            ChartPoint(date = point.sessionDate, value = value, brief = point.setsBrief)
        }
    }
    val seriesValues = remember(series) { series.map { it.value } }
    val seriesMax = remember(seriesValues) { seriesValues.maxOrNull() ?: 0.0 }

    var scrubIndex by remember(series) { mutableStateOf<Int?>(null) }
    val hapticsState = rememberUpdatedState(haptics)

    Column(modifier = modifier.fillMaxWidth()) {
        MetricSwitcher(
            metrics = metrics,
            selected = selectedMetric,
            onSelect = { selectedMetric = it; scrubIndex = null }
        )
        if (showRangeFilter) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RangeChip("近 1 月", rangeMonths == 1) { rangeMonths = 1; scrubIndex = null }
                RangeChip("近 3 月", rangeMonths == 3) { rangeMonths = 3; scrubIndex = null }
                RangeChip("全部", rangeMonths == 0) { rangeMonths = 0; scrubIndex = null }
            }
        }
        Spacer(Modifier.height(12.dp))

        if (series.isEmpty()) {
            EmptyChart(chartHeight)
            return@Column
        }

        val readoutIndex = scrubIndex ?: (series.size - 1)
        ChartReadout(
            series = series,
            index = readoutIndex,
            metric = selectedMetric,
            prValue = seriesMax
        )

        Spacer(Modifier.height(8.dp))
        CanvasChart(
            series = series,
            values = seriesValues,
            metric = selectedMetric,
            heightDp = chartHeight,
            scrubIndex = scrubIndex,
            onScrub = { index ->
                if (index != scrubIndex) {
                    scrubIndex = index
                    hapticsState.value.tick()
                }
            }
        )
    }
}

@Composable
private fun CanvasChart(
    series: List<ChartPoint>,
    values: List<Double>,
    metric: ChartMetric,
    heightDp: Int,
    scrubIndex: Int?,
    onScrub: (Int?) -> Unit
) {
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = remember {
        TextStyle(
            color = FitColors.TextSecondary,
            fontSize = 10.sp,
            fontFeatureSettings = "tnum"
        )
    }
    val scrubCallback = rememberUpdatedState(onScrub)

    Box(
        Modifier
            .fillMaxWidth()
            .height(heightDp.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(heightDp.dp)
                .pointerInput(series) {
                    detectTapGestures { offset ->
                        val index = nearestIndex(offset.x, size.width.toFloat(), series.size)
                        scrubCallback.value(index)
                    }
                }
                .pointerInput(series) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            val index = nearestIndex(offset.x, size.width.toFloat(), series.size)
                            scrubCallback.value(index)
                        },
                        onHorizontalDrag = { change, _ ->
                            val index = nearestIndex(change.position.x, size.width.toFloat(), series.size)
                            scrubCallback.value(index)
                        }
                    )
                }
        ) {
            drawChart(
                series = series,
                values = values,
                textMeasurer = textMeasurer,
                labelStyle = labelStyle,
                scrubIndex = scrubIndex
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawChart(
    series: List<ChartPoint>,
    values: List<Double>,
    textMeasurer: TextMeasurer,
    labelStyle: TextStyle,
    scrubIndex: Int?
) {
    val leftPadding = ChartGeometry.LEFT_PADDING
    val rightPadding = ChartGeometry.RIGHT_PADDING
    val topPadding = ChartGeometry.TOP_PADDING
    val bottomPadding = ChartGeometry.BOTTOM_PADDING
    val chartWidth = ChartGeometry.plotWidth(size.width)
    val chartHeight = (size.height - topPadding - bottomPadding).coerceAtLeast(1f)

    val range = ChartGeometry.range(values)

    fun xOf(index: Int): Float = ChartGeometry.xOf(index, series.size, size.width)

    fun yOf(value: Double): Float = ChartGeometry.yOf(value, range, size.height, topPadding)

    // Y 轴刻度
    val tickCount = 4
    for (i in 0..tickCount) {
        val value = range.min + range.span * i / tickCount
        val y = yOf(value)
        drawLine(
            color = FitColors.Hairline,
            start = Offset(leftPadding, y),
            end = Offset(size.width - rightPadding, y),
            strokeWidth = 1f
        )
        val label = textMeasurer.measure(formatTick(value), labelStyle)
        drawText(
            textLayoutResult = label,
            topLeft = Offset(leftPadding - label.size.width - 8f, y - label.size.height / 2f)
        )
    }

    // 负值与正值跨零时画出 0 基准线
    if (range.min < 0.0 && range.max > 0.0) {
        val zeroY = yOf(0.0)
        drawLine(
            color = FitColors.TextSecondary.copy(alpha = 0.7f),
            start = Offset(leftPadding, zeroY),
            end = Offset(size.width - rightPadding, zeroY),
            strokeWidth = 1.5f
        )
    }

    // 折线与渐变面积
    val linePath = Path()
    series.forEachIndexed { index, point ->
        val x = xOf(index)
        val y = yOf(point.value)
        if (index == 0) linePath.moveTo(x, y) else linePath.lineTo(x, y)
    }

    val baselineY = if (range.min <= 0.0 && range.max >= 0.0) yOf(0.0) else topPadding + chartHeight
    val areaPath = Path().apply {
        addPath(linePath)
        lineTo(xOf(series.size - 1), baselineY)
        lineTo(xOf(0), baselineY)
        close()
    }
    drawPath(
        path = areaPath,
        brush = Brush.verticalGradient(
            listOf(FitColors.Signal.copy(alpha = 0.20f), FitColors.Signal.copy(alpha = 0f)),
            startY = topPadding,
            endY = topPadding + chartHeight
        )
    )
    drawPath(
        path = linePath,
        color = FitColors.Signal,
        style = Stroke(width = 2.5f, cap = StrokeCap.Round)
    )

    // PR 基准虚线（历史最高点）
    if (series.size > 1) {
        val prValue = values.maxOrNull() ?: 0.0
        val prY = yOf(prValue)
        drawLine(
            color = FitColors.TextSecondary.copy(alpha = 0.6f),
            start = Offset(leftPadding, prY),
            end = Offset(size.width - rightPadding, prY),
            strokeWidth = 1.5f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 7f), 0f)
        )
    }

    // 节点
    series.forEachIndexed { index, point ->
        val center = Offset(xOf(index), yOf(point.value))
        drawCircle(color = FitColors.Signal, radius = 3.5f, center = center)
    }

    // 探针十字线
    if (scrubIndex != null && scrubIndex in series.indices) {
        val point = series[scrubIndex]
        val x = xOf(scrubIndex)
        val y = yOf(point.value)
        drawLine(
            color = FitColors.TextPrimary.copy(alpha = 0.35f),
            start = Offset(x, topPadding),
            end = Offset(x, topPadding + chartHeight),
            strokeWidth = 1f
        )
        drawCircle(color = FitColors.TextPrimary, radius = 5f, center = Offset(x, y))
        drawCircle(color = FitColors.Black, radius = 2f, center = Offset(x, y))
    }

    // X 轴首尾日期（MM.DD，避免 take(5) 截出 "2026-"）
    val firstLabel = textMeasurer.measure(ChartGeometry.formatDateAxis(series.first().date), labelStyle)
    drawText(firstLabel, topLeft = Offset(leftPadding, size.height - bottomPadding + 6f))
    if (series.size > 1) {
        val lastLabel = textMeasurer.measure(ChartGeometry.formatDateAxis(series.last().date), labelStyle)
        drawText(
            lastLabel,
            topLeft = Offset(size.width - rightPadding - lastLabel.size.width, size.height - bottomPadding + 6f)
        )
    }
}

private fun nearestIndex(x: Float, width: Float, count: Int): Int =
    ChartGeometry.nearestIndex(x, width, count)

@Composable
private fun ChartReadout(
    series: List<ChartPoint>,
    index: Int,
    metric: ChartMetric,
    prValue: Double
) {
    val point = series.getOrNull(index) ?: series.lastOrNull() ?: return
    val previous = series.getOrNull(index - 1)
    val delta = previous?.let { point.value - it.value }
    val isPr = point.value >= prValue - 1e-9

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Bottom) {
            NumericText(
                text = formatValue(point.value) + " " + metric.unit,
                size = 26,
                color = FitColors.TextPrimary,
                weight = FontWeight.Light
            )
            Spacer(Modifier.width(10.dp))
            if (delta != null && abs(delta) > 1e-9) {
                NumericText(
                    text = (if (delta > 0) "+" else "") + formatValue(delta),
                    size = 13,
                    color = if (delta > 0) FitColors.Success else FitColors.Danger
                )
            }
            if (isPr) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .border(1.dp, FitColors.Signal, RoundedCornerShape(2.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    MicroLabel("PR", color = FitColors.Signal)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = point.date,
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = FitColors.TextSecondary
        )
        if (point.brief.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = point.brief,
                style = numericStyle(12, FontWeight.Normal),
                color = FitColors.TextSecondary
            )
        }
    }
}

@Composable
private fun MetricSwitcher(
    metrics: List<ChartMetric>,
    selected: ChartMetric,
    onSelect: (ChartMetric) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        metrics.forEach { metric ->
            val active = metric == selected
            Box(
                Modifier
                    .background(if (active) FitColors.Signal else Color.Transparent, RoundedCornerShape(2.dp))
                    .border(1.dp, if (active) FitColors.Signal else FitColors.Hairline, RoundedCornerShape(2.dp))
                    .clickable { onSelect(metric) }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = metric.label,
                    style = numericStyle(11, FontWeight.Medium),
                    color = if (active) FitColors.Black else FitColors.TextSecondary
                )
            }
        }
    }
}

@Composable
private fun RangeChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .border(1.dp, if (active) FitColors.TextPrimary else FitColors.Hairline, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        MicroLabel(label, color = if (active) FitColors.TextPrimary else FitColors.TextSecondary)
    }
}

@Composable
private fun EmptyChart(heightDp: Int) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .background(FitColors.Surface, RoundedCornerShape(2.dp)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            MicroLabel("还没有数据")
            Spacer(Modifier.height(4.dp))
            MicroLabel("完成第一组后自动生成曲线", color = FitColors.TextSecondary)
        }
    }
}

private fun formatTick(value: Double): String =
    if (abs(value) >= 100) value.roundToInt().toString()
    else ((value * 10).roundToInt() / 10.0).toString()

private fun formatValue(value: Double): String {
    val rounded = (value * 10).roundToInt() / 10.0
    return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString() else rounded.toString()
}

private fun parseDateMillis(date: String): Long? = runCatching {
    val parts = date.split('-')
    if (parts.size != 3) return null
    val year = parts[0].toInt()
    val month = parts[1].toInt()
    val day = parts[2].toInt()
    java.util.Calendar.getInstance().apply {
        clear()
        set(year, month - 1, day)
    }.timeInMillis
}.getOrNull()
