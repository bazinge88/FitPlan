package com.suyi.fit.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens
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
    Box(modifier.fillMaxWidth().height(1.dp).background(color.copy(alpha = 0.55f)))
}

@Composable
fun MicroLabel(text: String, color: Color = FitColors.TextSecondary, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1
    )
}

/** 主按钮：信号橙、16dp 圆角、64dp 拇指热区、按压缩放。 */
@Composable
fun SignalButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val background by animateColorAsState(if (enabled) FitColors.Signal else FitColors.SurfaceHigh, label = "signalBg")
    val content = if (enabled) FitColors.Black else FitColors.TextSecondary
    Box(
        modifier = modifier
            .height(64.dp)
            .clip(RoundedCornerShape(FitDimens.ControlRadius + 4.dp))
            .background(background)
            .fitPressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, style = numericStyle(16, FontWeight.Bold), color = content)
    }
}

@Composable
fun GhostButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(FitDimens.ControlRadius))
            .background(FitColors.SurfaceHigh.copy(alpha = if (enabled) 0.9f else 0.4f))
            .fitPressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            color = if (enabled) FitColors.TextPrimary else FitColors.TextTertiary,
            maxLines = 1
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
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(RoundedCornerShape(FitDimens.SmallRadius + 2.dp))
            .background(FitColors.SurfaceHigh)
            .fitPressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        NumericText(text = label, size = 15, color = FitColors.TextPrimary, weight = FontWeight.Medium)
    }
}

@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Pill(text = text, color = color, filled = true, modifier = modifier)
}

/** 紧凑数字输入面板：零系统键盘。支持小数、整数、可选负号（助力减重）与清空模式。 */
@Composable
fun NumberPad(
    title: String,
    initial: String,
    allowDecimal: Boolean,
    unit: String,
    modifier: Modifier = Modifier,
    allowNegative: Boolean = false,
    allowEmpty: Boolean = false,
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var buffer by remember(initial) { mutableStateOf(initial) }

    var replaceOnInput by remember(initial) { mutableStateOf(true) }
    val maxLen = if (allowNegative) 7 else 6
    Column(modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MicroLabel(title, color = FitColors.TextSecondary)
            Spacer(Modifier.width(8.dp))
            MicroLabel(unit, color = FitColors.TextTertiary)
            Spacer(Modifier.weight(1f))
            if (allowNegative) {
                StepButton("±") {
                    buffer = com.suyi.fit.domain.Invariants.toggleWeightSign(buffer)
                    replaceOnInput = false
                }
                Spacer(Modifier.width(6.dp))
            }
            if (allowEmpty) {
                GhostButton(text = "清空", modifier = Modifier.width(68.dp)) {
                    buffer = ""
                    replaceOnInput = false
                }
                Spacer(Modifier.width(6.dp))
            }
            GhostButton(text = "取消", modifier = Modifier.width(68.dp), onClick = onCancel)
        }
        Spacer(Modifier.height(10.dp))
        NumericText(
            text = when {
                buffer.isEmpty() -> if (allowEmpty) "待填" else "0"
                else -> buffer
            },
            size = 48,
            color = FitColors.Signal,
            weight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(16.dp))
        val keys = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf(if (allowDecimal) "." else "清空", "0", "⌫")
        )
        keys.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { key ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .clip(RoundedCornerShape(FitDimens.ControlRadius))
                            .background(if (key.isNotEmpty()) FitColors.SurfaceHigh else Color.Transparent)
                            .clickable(enabled = key.isNotEmpty()) {
                                buffer = when (key) {
                                    "清空" -> ""
                                    "⌫" -> buffer.dropLast(1)
                                    "." -> when {
                                        buffer.contains('.') -> buffer
                                        buffer.isEmpty() -> "0."
                                        buffer == "-" -> "-0."
                                        else -> buffer + "."
                                    }
                                    else -> if (replaceOnInput) key else (buffer + key).take(maxLen)
                                }
                                replaceOnInput = false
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
            enabled = buffer.toDoubleOrNull() != null || (allowEmpty && buffer.isEmpty()),
            onClick = { onConfirm(buffer) }
        )
    }
}
