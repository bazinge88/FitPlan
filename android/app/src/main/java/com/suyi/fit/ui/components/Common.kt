package com.suyi.fit.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.numericStyle

/** 全局等宽数字文本：重量 / 次数 / 倒计时 / 曲线刻度统一走这里。 */
@Composable
fun NumericText(
    text: String,
    size: Int = 18,
    color: Color = FitColors.TextPrimary,
    weight: FontWeight = FontWeight.SemiBold,
    modifier: Modifier = Modifier,
    align: TextAlign? = null
) {
    Text(
        text = text,
        modifier = modifier,
        style = numericStyle(size, weight),
        color = color,
        maxLines = 1,
        textAlign = align
    )
}

@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color = FitColors.Hairline) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

@Composable
fun MicroLabel(text: String, color: Color = FitColors.TextSecondary, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1
    )
}

/** 瑞士极简主按钮：直角、纯信号色、72dp 拇指热区。 */
@Composable
fun SignalButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val background = if (enabled) FitColors.Signal else FitColors.SurfaceHigh
    val content = if (enabled) FitColors.Black else FitColors.TextSecondary
    Box(
        modifier = modifier
            .height(72.dp)
            .background(background, RoundedCornerShape(2.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, style = numericStyle(17, FontWeight.Bold), color = content)
    }
}

@Composable
fun GhostButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(48.dp)
            .border(1.dp, if (enabled) FitColors.Hairline else FitColors.SurfaceHigh, RoundedCornerShape(2.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
            color = if (enabled) FitColors.TextPrimary else FitColors.TextSecondary
        )
    }
}

/** 步进器：48dp 触控目标，长按不加速（避免误触）。 */
@Composable
fun StepButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .size(48.dp)
            .border(1.dp, FitColors.Hairline, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        NumericText(text = label, size = 15, color = FitColors.TextPrimary, weight = FontWeight.Medium)
    }
}

@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .border(1.dp, color, RoundedCornerShape(2.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        MicroLabel(text = text, color = color)
    }
}

/**
 * 紧凑数字输入面板：零系统键盘。支持小数与整数两种模式。
 * 完全本地 state，不污染上层状态机。
 */
@Composable
fun NumberPad(
    title: String,
    initial: String,
    allowDecimal: Boolean,
    unit: String,
    modifier: Modifier = Modifier,
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var buffer by remember(initial) { mutableStateOf(initial) }

    Column(modifier = modifier.fillMaxWidth().padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MicroLabel(title, color = FitColors.TextSecondary)
            Spacer(Modifier.width(8.dp))
            MicroLabel(unit, color = FitColors.TextSecondary)
            Spacer(Modifier.weight(1f))
            GhostButton(text = "取消", modifier = Modifier.width(72.dp), onClick = onCancel)
        }
        Spacer(Modifier.height(8.dp))
        NumericText(
            text = buffer.ifEmpty { "0" },
            size = 44,
            color = FitColors.Signal,
            weight = FontWeight.Light
        )
        Spacer(Modifier.height(16.dp))
        val keys = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf(if (allowDecimal) "." else "", "0", "⌫")
        )
        keys.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { key ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .background(FitColors.Surface, RoundedCornerShape(2.dp))
                            .clickable(enabled = key.isNotEmpty()) {
                                buffer = when (key) {
                                    "⌫" -> buffer.dropLast(1)
                                    "." -> if (buffer.contains('.')) buffer else if (buffer.isEmpty()) "0." else buffer + "."
                                    else -> (buffer + key).take(6)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        NumericText(text = key, size = 20, weight = FontWeight.Medium)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        SignalButton(
            text = "确认",
            modifier = Modifier.fillMaxWidth(),
            onClick = { onConfirm(buffer) }
        )
    }
}
