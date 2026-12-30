package com.suyi.fit.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.suyi.fit.domain.RestKind
import com.suyi.fit.domain.fsm.RestState
import com.suyi.fit.platform.MonotonicClock
import com.suyi.fit.ui.components.FitCard
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.ProgressRing
import com.suyi.fit.ui.components.fitPressScale
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens
import kotlinx.coroutines.delay

/**
 * 休息环：全屏唯一的高频重组区（Fit 3.0）。
 *
 * 关键约束（铁律，不可破坏）：
 * 1. 剩余毫秒完全由 rest.remainingMs(clock.elapsedRealtimeMs(), clock.wallClockMs()) 派生，绝不累加 delay；
 * 2. tick 对齐整秒（倒计时只显示秒）只驱动本 composable 的局部 state，父级训练主屏不参与重组；
 * 3. LaunchedEffect(rest, remainingMs <= 0L) 触发 onElapsed，回调经 rememberUpdatedState 取最新引用；
 * 4. 环与倒计时数字都只读局部 state，颜色语义 INTRA_SET -> Success / 其余 -> Signal 保持不变。
 */
@Composable
fun RestBar(
    rest: RestState,
    clock: MonotonicClock,
    nextLabel: String? = null,
    onAdjust: (Int) -> Unit,
    onSkip: () -> Unit,
    onElapsed: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = if (rest.kind == RestKind.INTRA_SET) FitColors.Success else FitColors.Signal
    val kindLabel = if (rest.kind == RestKind.INTRA_SET) "群聚微间歇" else "组间休息"

    FitCard(
        modifier = modifier.fillMaxWidth(),
        background = FitColors.SurfaceHigh,
        contentPadding = PaddingValues(FitDimens.CardPadding)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RestCountdown(rest = rest, clock = clock, accent = accent, onElapsed = onElapsed)
            Spacer(Modifier.width(FitDimens.GapMd))
            Column(Modifier.weight(1f)) {
                Text(
                    text = kindLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = accent
                )
                if (nextLabel != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "下一组 · " + nextLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = FitColors.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(Modifier.height(FitDimens.GapSm))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RestChip("−15s", Modifier.width(60.dp)) { onAdjust(-15) }
            RestChip("+15s", Modifier.width(60.dp)) { onAdjust(15) }
            GhostButton(text = "结束休息", modifier = Modifier.weight(1f), onClick = onSkip)
        }
    }
}

/**
 * 倒计时只在这个叶子节点里重组：每秒的剩余时间变化不会连带重绘整个休息卡。
 * 剩余毫秒仍完全由 rest.remainingMs(clock...) 派生，绝不累加 delay。
 */
@Composable
private fun RestCountdown(
    rest: RestState,
    clock: MonotonicClock,
    accent: Color,
    onElapsed: () -> Unit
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
            // 倒计时只显示整秒：对齐到下一个整秒边界再唤醒，
            // 避免 120ms 轮询 + 每次目标变化都重启 600ms 环形动画（120Hz 持续重绘）。
            val untilNextSecond = now % 1_000L
            delay((if (untilNextSecond == 0L) 1_000L else untilNextSecond).coerceAtLeast(16L))
        }
    }

    LaunchedEffect(rest, remainingMs <= 0L) {
        if (remainingMs <= 0L) elapsedCallback.value()
    }

    val totalMs = (rest.durationSec.coerceAtLeast(1) * 1_000L).toFloat()
    val remainingFraction = (remainingMs.toFloat() / totalMs).coerceIn(0f, 1f)
    ProgressRing(
        progress = remainingFraction,
        modifier = Modifier.size(92.dp),
        color = accent,
        trackColor = FitColors.Hairline,
        strokeWidth = 8.dp,
        animate = false
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            NumericText(
                text = formatDuration(remainingMs),
                size = if (remainingMs >= 600_000L) 21 else 27,
                color = FitColors.TextPrimary,
                weight = FontWeight.Light
            )
            if (remainingMs <= 0L) {
                MicroLabel(text = "已结束", color = FitColors.TextTertiary)
            }
        }
    }
}

/** 休息调节按钮：48dp 触控目标 + 按压回弹。 */
@Composable
private fun RestChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(FitDimens.ControlRadius)
    Box(
        modifier = modifier
            .height(FitDimens.TapTarget)
            .clip(shape)
            .background(FitColors.Surface)
            .fitPressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        NumericText(text = label, size = 14, color = FitColors.TextSecondary, weight = FontWeight.Medium)
    }
}

private fun formatDuration(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) + 999L) / 1000L
    val minutes = total / 60
    val seconds = total % 60
    return if (minutes > 0) minutes.toString() + ":" + seconds.toString().padStart(2, '0') else seconds.toString()
}
