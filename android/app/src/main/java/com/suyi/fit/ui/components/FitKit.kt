package com.suyi.fit.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens
import com.suyi.fit.ui.theme.numericStyle

/** 按压回弹：给主要可点击元素提供触感化的视觉反馈。 */
@Composable
fun Modifier.fitPressScale(interactionSource: MutableInteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, label = "pressScale")
    return this.graphicsLayer { scaleX = scale; scaleY = scale }
}

/** 通用卡片：20dp 圆角 + 分层表面，可选点击。 */
@Composable
fun FitCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    background: Color = FitColors.Surface,
    borderColor: Color = Color.Transparent,
    contentPadding: PaddingValues = PaddingValues(FitDimens.CardPadding),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(FitDimens.CardRadius)
    val withBorder = if (borderColor != Color.Transparent) {
        Modifier.border(1.dp, borderColor, shape)
    } else {
        Modifier
    }
    val base = if (onClick != null) {
        val interaction = remember { MutableInteractionSource() }
        Modifier
            .clip(shape)
            .background(background)
            .then(withBorder)
            .fitPressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    } else {
        Modifier.clip(shape).background(background).then(withBorder)
    }
    Column(modifier.then(base).padding(contentPadding), content = content)
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = FitColors.TextPrimary)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = FitColors.TextSecondary)
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun Pill(
    text: String,
    color: Color = FitColors.Signal,
    filled: Boolean = false,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(FitDimens.PillRadius)
    Box(
        modifier
            .clip(shape)
            .background(if (filled) color.copy(alpha = 0.14f) else FitColors.SurfaceHigh)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
    }
}

@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = FitColors.Signal,
    enabled: Boolean = true
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FitDimens.ControlRadius))
            .background(FitColors.SurfaceHigh)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEachIndexed { index, label ->
            val active = index == selectedIndex
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(FitDimens.SmallRadius))
                    .background(if (active) activeColor else Color.Transparent)
                    .selectable(active, enabled = enabled, role = Role.Tab) { onSelect(index) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = when {
                        !active -> FitColors.TextSecondary
                        activeColor.luminance() > 0.3f -> FitColors.Black
                        else -> FitColors.TextPrimary
                    },
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    accent: Color = FitColors.TextPrimary
) {
    Column(
        modifier
            .clip(RoundedCornerShape(FitDimens.ControlRadius))
            .background(FitColors.Surface)
            .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = FitColors.TextSecondary, maxLines = 1)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = numericStyle(20, FontWeight.SemiBold), color = accent, maxLines = 1)
            if (unit != null) {
                Spacer(Modifier.width(3.dp))
                Text(unit, style = MaterialTheme.typography.bodySmall, color = FitColors.TextSecondary)
            }
        }
    }
}

@Composable
fun ProgressRing(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = FitColors.Signal,
    trackColor: Color = FitColors.Hairline,
    strokeWidth: Dp = 8.dp,
    animate: Boolean = true,
    content: @Composable BoxScope.() -> Unit = {}
) {
    val target = progress.coerceIn(0f, 1f)
    // animate=false 时不创建 Animatable：省掉一次动画帧，只保留数值刷新那一帧。
    val animation = if (animate) {
        animateFloatAsState(
            targetValue = target,
            animationSpec = tween(durationMillis = 600),
            label = "ringProgress"
        )
    } else {
        null
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val animated = animation?.value ?: target
            val sw = strokeWidth.toPx()
            val inset = sw / 2f
            val arcSize = Size(size.width - sw, size.height - sw)
            drawArc(trackColor, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(sw, cap = StrokeCap.Round))
            if (animated > 0f) {
                drawArc(color, -90f, 360f * animated, false, Offset(inset, inset), arcSize, style = Stroke(sw, cap = StrokeCap.Round))
            }
        }
        content()
    }
}

@Composable
fun IconAction(
    icon: FitIcon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = FitColors.TextSecondary,
    background: Color = Color.Transparent,
    size: Dp = 48.dp
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(background)
            .fitPressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        FitIcon(icon, tint = tint, size = (size * 0.44f).coerceAtLeast(18.dp))
    }
}

@Composable
fun FitTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    largeTitle: Boolean = false
) {
    Row(
        modifier.fillMaxWidth().padding(top = if (largeTitle) 12.dp else 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconAction(FitIcon.CHEVRON_LEFT, "返回", onBack)
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = FitColors.TextSecondary
                )
                Spacer(Modifier.height(2.dp))
            }
            Text(
                text = title,
                style = if (largeTitle) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineMedium,
                color = FitColors.TextPrimary,
                maxLines = 1
            )
        }
        actions()
    }
}

@Composable
fun FitEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: FitIcon = FitIcon.DUMBBELL
) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        FitIcon(icon, tint = FitColors.TextTertiary, size = 36.dp)
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = FitColors.TextSecondary)
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = FitColors.TextTertiary)
        }
    }
}

data class FitNavItem(val label: String, val icon: FitIcon)

@Composable
fun FitBottomNav(
    items: List<FitNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth().background(FitColors.Background)) {
        Hairline(color = FitColors.Hairline)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items.forEachIndexed { index, item ->
                val active = index == selectedIndex
                val tint by animateColorAsState(
                    if (active) FitColors.Signal else FitColors.TextTertiary,
                    label = "navTint"
                )
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(FitDimens.ControlRadius))
                        .selectable(active, role = Role.Tab) { onSelect(index) }
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        Modifier.width(56.dp).height(29.dp).clip(CircleShape)
                            .background(if (active) FitColors.Signal.copy(alpha = .14f) else Color.Transparent),
                        contentAlignment = Alignment.Center
                    ) {
                        FitIcon(item.icon, tint = tint, size = 23.dp)
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(item.label, style = MaterialTheme.typography.labelSmall, color = tint)
                }
            }
        }
    }
}
