package com.suyi.fit.ui.workout

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.suyi.fit.domain.RestKind
import com.suyi.fit.domain.fsm.RestState
import com.suyi.fit.platform.MonotonicClock
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.numericStyle
import kotlinx.coroutines.delay

/**
 * 休息计时条：全屏唯一的高频重组区。
 *
 * 关键约束：
 * 1. 剩余毫秒完全由"目标单调时间戳 - 当前 elapsedRealtime"派生，绝不累加 delay；
 * 2. tick 只驱动本 composable 的局部 state，父级训练主屏不参与重组；
 * 3. 进度条用 Canvas 绘制，避免 fraction 型布局修饰符在极端值下的边界问题。
 */
@Composable
fun RestBar(
    rest: RestState,
    clock: MonotonicClock,
    onAdjust: (Int) -> Unit,
    onSkip: () -> Unit,
    onElapsed: () -> Unit,
    modifier: Modifier = Modifier
) {
    val elapsedCallback = rememberUpdatedState(onElapsed)
    var remainingMs by remember(rest) {
        mutableLongStateOf(rest.remainingMs(clock.elapsedRealtimeMs(), clock.wallClockMs()))
    }

    LaunchedEffect(rest) {
        while (true) {
            val now = rest.remainingMs(clock.elapsedRealtimeMs(), clock.wallClockMs())
            remainingMs = now
            if (now <= 0L) break
            delay(120L)
        }
    }

    LaunchedEffect(rest, remainingMs <= 0L) {
        if (remainingMs <= 0L) elapsedCallback.value()
    }

    val totalMs = (rest.durationSec.coerceAtLeast(1) * 1_000L).toFloat()
    val progress = (remainingMs.toFloat() / totalMs).coerceIn(0f, 1f)
    val accent = if (rest.kind == RestKind.INTRA_SET) FitColors.Success else FitColors.Signal

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(FitColors.SurfaceHigh, RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
    ) {
        Canvas(Modifier.fillMaxWidth().height(3.dp)) {
            drawRect(color = FitColors.Hairline, topLeft = Offset.Zero, size = Size(size.width, size.height))
            drawRect(
                color = accent,
                topLeft = Offset.Zero,
                size = Size(size.width * progress, size.height)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                MicroLabel(
                    text = if (rest.kind == RestKind.INTRA_SET) "群聚微间歇" else "组间休息",
                    color = accent
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = formatDuration(remainingMs),
                        style = numericStyle(34, FontWeight.Light),
                        color = FitColors.TextPrimary
                    )
                    Spacer(Modifier.width(4.dp))
                    MicroLabel("秒", modifier = Modifier.padding(bottom = 6.dp))
                }
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RestChip("−15") { onAdjust(-15) }
                RestChip("+15") { onAdjust(15) }
                RestChip("结束休息") { onSkip() }
            }
        }
    }
}

@Composable
private fun RestChip(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(44.dp)
            .width(72.dp)
            .background(FitColors.Surface, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        NumericText(text = label, size = 14, color = FitColors.TextPrimary)
    }
}

private fun formatDuration(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val minutes = total / 60
    val seconds = total % 60
    return if (minutes > 0) minutes.toString() + ":" + seconds.toString().padStart(2, '0') else seconds.toString()
}
