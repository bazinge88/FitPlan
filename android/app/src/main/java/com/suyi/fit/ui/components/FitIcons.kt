package com.suyi.fit.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.suyi.fit.ui.theme.FitColors

/** 自绘线性图标（零图标库依赖）。 */
enum class FitIcon {
    TODAY, HISTORY, INSIGHTS, SETTINGS, EDIT, CLOSE, PLUS, MINUS,
    CHEVRON_LEFT, CHEVRON_RIGHT, CHEVRON_DOWN, DUMBBELL, TIMER, TROPHY, FLAME, CHECK,
    DELETE, PLAY, PAUSE, PLATE, TREND, CALENDAR, MORE, SPARK, VIDEO
}

@Composable
fun FitIcon(
    icon: FitIcon,
    modifier: Modifier = Modifier,
    tint: Color = FitColors.TextPrimary,
    size: Dp = 24.dp
) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = (w * 0.085f).coerceAtLeast(2.2f)
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun pt(x: Float, y: Float) = Offset(x * w, y * h)
        fun ln(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(tint, pt(x1, y1), pt(x2, y2), strokeWidth = sw, cap = StrokeCap.Round)
        }
        fun poly(points: List<Pair<Float, Float>>, close: Boolean = false) {
            val path = Path()
            points.forEachIndexed { index, (x, y) ->
                if (index == 0) path.moveTo(x * w, y * h) else path.lineTo(x * w, y * h)
            }
            if (close) path.close()
            drawPath(path, tint, style = stroke)
        }
        when (icon) {
            FitIcon.TODAY, FitIcon.DUMBBELL -> {
                ln(0.24f, 0.5f, 0.76f, 0.5f)
                drawRoundRect(tint, pt(0.06f, 0.29f), Size(w * 0.15f, h * 0.42f), CornerRadius(w * 0.06f))
                drawRoundRect(tint, pt(0.79f, 0.29f), Size(w * 0.15f, h * 0.42f), CornerRadius(w * 0.06f))
                drawRoundRect(tint, pt(0.24f, 0.34f), Size(w * 0.08f, h * 0.32f), CornerRadius(w * 0.03f))
                drawRoundRect(tint, pt(0.68f, 0.34f), Size(w * 0.08f, h * 0.32f), CornerRadius(w * 0.03f))
            }
            FitIcon.HISTORY -> {
                drawArc(tint, -80f, 320f, false, pt(0.14f, 0.14f), Size(w * 0.72f, h * 0.72f), style = stroke)
                ln(0.5f, 0.5f, 0.5f, 0.28f)
                ln(0.5f, 0.5f, 0.68f, 0.58f)
            }
            FitIcon.INSIGHTS -> {
                ln(0.18f, 0.84f, 0.18f, 0.58f)
                ln(0.5f, 0.84f, 0.5f, 0.28f)
                ln(0.82f, 0.84f, 0.82f, 0.46f)
                ln(0.1f, 0.88f, 0.9f, 0.88f)
            }
            FitIcon.SETTINGS -> {
                ln(0.14f, 0.28f, 0.86f, 0.28f)
                ln(0.14f, 0.52f, 0.86f, 0.52f)
                ln(0.14f, 0.76f, 0.86f, 0.76f)
                drawCircle(tint, w * 0.075f, pt(0.34f, 0.28f))
                drawCircle(tint, w * 0.075f, pt(0.64f, 0.52f))
                drawCircle(tint, w * 0.075f, pt(0.44f, 0.76f))
            }
            FitIcon.EDIT -> {
                ln(0.24f, 0.76f, 0.72f, 0.28f)
                ln(0.24f, 0.76f, 0.34f, 0.78f)
                ln(0.34f, 0.78f, 0.32f, 0.68f)
                ln(0.2f, 0.84f, 0.8f, 0.84f)
            }
            FitIcon.CLOSE -> {
                ln(0.24f, 0.24f, 0.76f, 0.76f)
                ln(0.76f, 0.24f, 0.24f, 0.76f)
            }
            FitIcon.PLUS -> {
                ln(0.5f, 0.2f, 0.5f, 0.8f)
                ln(0.2f, 0.5f, 0.8f, 0.5f)
            }
            FitIcon.MINUS -> ln(0.22f, 0.5f, 0.78f, 0.5f)
            FitIcon.CHEVRON_LEFT -> poly(listOf(0.62f to 0.2f, 0.32f to 0.5f, 0.62f to 0.8f))
            FitIcon.CHEVRON_RIGHT -> poly(listOf(0.38f to 0.2f, 0.68f to 0.5f, 0.38f to 0.8f))
            FitIcon.CHEVRON_DOWN -> poly(listOf(0.2f to 0.38f, 0.5f to 0.68f, 0.8f to 0.38f))
            FitIcon.TIMER -> {
                drawCircle(tint, w * 0.34f, pt(0.5f, 0.56f), style = stroke)
                ln(0.5f, 0.56f, 0.5f, 0.38f)
                ln(0.5f, 0.56f, 0.62f, 0.62f)
                ln(0.5f, 0.14f, 0.5f, 0.24f)
                ln(0.4f, 0.12f, 0.6f, 0.12f)
            }
            FitIcon.TROPHY -> {
                poly(listOf(0.32f to 0.2f, 0.68f to 0.2f, 0.64f to 0.48f, 0.5f to 0.62f, 0.36f to 0.48f), close = true)
                ln(0.5f, 0.62f, 0.5f, 0.8f)
                ln(0.34f, 0.84f, 0.66f, 0.84f)
                ln(0.3f, 0.3f, 0.18f, 0.3f)
                ln(0.18f, 0.3f, 0.26f, 0.46f)
                ln(0.7f, 0.3f, 0.82f, 0.3f)
                ln(0.82f, 0.3f, 0.74f, 0.46f)
            }
            FitIcon.FLAME -> {
                val path = Path()
                path.moveTo(0.5f * w, 0.1f * h)
                path.quadraticBezierTo(0.78f * w, 0.36f * h, 0.68f * w, 0.62f * h)
                path.quadraticBezierTo(0.62f * w, 0.82f * h, 0.5f * w, 0.86f * h)
                path.quadraticBezierTo(0.32f * w, 0.82f * h, 0.3f * w, 0.62f * h)
                path.quadraticBezierTo(0.28f * w, 0.46f * h, 0.42f * w, 0.36f * h)
                path.quadraticBezierTo(0.46f * w, 0.48f * h, 0.54f * w, 0.46f * h)
                path.quadraticBezierTo(0.56f * w, 0.28f * h, 0.5f * w, 0.1f * h)
                path.close()
                drawPath(path, tint)
            }
            FitIcon.CHECK -> poly(listOf(0.2f to 0.52f, 0.42f to 0.74f, 0.8f to 0.28f))
            FitIcon.DELETE -> {
                ln(0.22f, 0.32f, 0.78f, 0.32f)
                ln(0.4f, 0.2f, 0.6f, 0.2f)
                drawRect(tint, pt(0.3f, 0.38f), Size(w * 0.4f, h * 0.44f), style = stroke)
                ln(0.44f, 0.48f, 0.44f, 0.7f)
                ln(0.56f, 0.48f, 0.56f, 0.7f)
            }
            FitIcon.PLAY -> {
                val path = Path()
                path.moveTo(0.3f * w, 0.2f * h)
                path.lineTo(0.78f * w, 0.5f * h)
                path.lineTo(0.3f * w, 0.8f * h)
                path.close()
                drawPath(path, tint)
            }
            FitIcon.PAUSE -> {
                drawRoundRect(tint, pt(0.28f, 0.22f), Size(w * 0.14f, h * 0.56f), CornerRadius(w * 0.04f))
                drawRoundRect(tint, pt(0.58f, 0.22f), Size(w * 0.14f, h * 0.56f), CornerRadius(w * 0.04f))
            }
            FitIcon.PLATE -> {
                drawCircle(tint, w * 0.36f, pt(0.5f, 0.5f), style = stroke)
                drawCircle(tint, w * 0.1f, pt(0.5f, 0.5f), style = stroke)
            }
            FitIcon.TREND -> {
                poly(listOf(0.16f to 0.68f, 0.36f to 0.46f, 0.52f to 0.6f, 0.82f to 0.28f))
                ln(0.72f, 0.28f, 0.82f, 0.28f)
                ln(0.82f, 0.28f, 0.82f, 0.38f)
            }
            FitIcon.CALENDAR -> {
                drawRoundRect(tint, pt(0.18f, 0.26f), Size(w * 0.64f, h * 0.58f), CornerRadius(w * 0.08f), style = stroke)
                ln(0.18f, 0.44f, 0.82f, 0.44f)
                ln(0.34f, 0.16f, 0.34f, 0.3f)
                ln(0.66f, 0.16f, 0.66f, 0.3f)
            }
            FitIcon.MORE -> {
                drawCircle(tint, w * 0.065f, pt(0.28f, 0.5f))
                drawCircle(tint, w * 0.065f, pt(0.5f, 0.5f))
                drawCircle(tint, w * 0.065f, pt(0.72f, 0.5f))
            }
            FitIcon.SPARK -> {
                val path = Path()
                path.moveTo(0.5f * w, 0.14f * h)
                path.lineTo(0.59f * w, 0.41f * h)
                path.lineTo(0.86f * w, 0.5f * h)
                path.lineTo(0.59f * w, 0.59f * h)
                path.lineTo(0.5f * w, 0.86f * h)
                path.lineTo(0.41f * w, 0.59f * h)
                path.lineTo(0.14f * w, 0.5f * h)
                path.lineTo(0.41f * w, 0.41f * h)
                path.close()
                drawPath(path, tint, style = stroke)
            }
            FitIcon.VIDEO -> {
                drawRoundRect(tint, pt(0.14f, 0.28f), Size(w * 0.48f, h * 0.44f), CornerRadius(w * 0.08f), style = stroke)
                poly(listOf(0.64f to 0.4f, 0.86f to 0.3f, 0.86f to 0.7f, 0.64f to 0.6f))
            }
        }
    }
}
