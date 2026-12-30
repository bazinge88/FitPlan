package com.suyi.fit.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.suyi.fit.domain.PlanBlock
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.fsm.BlockProgress
import com.suyi.fit.ui.components.FitCard
import com.suyi.fit.ui.components.FitIcon
import com.suyi.fit.ui.components.FitTopBar
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.IconAction
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.SectionHeader
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens

/**
 * 非线性切换与自由编排抽屉：当日跳块 / 恢复已跳过块 / 调整本次顺序 / 跨日切换。
 * 顺序与组数默认仅本次生效，用户主动点击"保存到模板"才写回计划表。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwitchBlockSheet(
    days: List<PlanDay>,
    sessionBlocks: List<PlanBlock>,
    currentDayId: String,
    currentDayTitle: String,
    currentBlockId: String?,
    progress: Map<String, BlockProgress>,
    onJumpBlock: (String) -> Unit,
    onSkipBlock: (String) -> Unit,
    onMoveBlock: (String, Int) -> Unit,
    onSyncToTemplate: () -> Unit,
    onSwitchDay: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FitColors.Black
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FitDimens.ScreenPadding)
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        ) {
            FitTopBar(
                title = "动作顺序与切换",
                actions = { IconAction(FitIcon.CLOSE, "关闭切换", onDismiss) }
            )

            Spacer(Modifier.height(FitDimens.GapSm))
            SectionHeader(title = currentDayTitle)
            MicroLabel("点卡片切换或恢复跳过动作 · 默认仅本次训练生效", color = FitColors.TextTertiary)
            Spacer(Modifier.height(FitDimens.GapXs))

            if (sessionBlocks.isEmpty()) {
                MicroLabel("本日暂无可切换的动作块", color = FitColors.TextSecondary)
            } else {
                sessionBlocks.forEachIndexed { index, block ->
                    val p = progress[block.id]
                    val logged = p?.setsLogged ?: 0
                    val skippedCount = p?.setsSkipped ?: 0
                    val isSkipped = p?.skipped == true
                    val isDone = p?.done == true
                    val active = block.id == currentBlockId
                    val planned = (block.slots.size * block.roundsMin).coerceAtLeast(1)
                    val fraction = if (isDone) 1f else (logged.toFloat() / planned).coerceIn(0f, 1f)
                    val jump: (() -> Unit)? = if (active && !isSkipped) null else ({ onJumpBlock(block.id) })

                    val statusText = when {
                        isSkipped -> "已跳过 · 点此恢复"
                        active -> "进行中"
                        isDone -> "已完成 $logged 组"
                        skippedCount > 0 -> "$logged 组 · 跳$skippedCount"
                        else -> "$logged/${planned} 组"
                    }
                    val statusColor = when {
                        isSkipped -> FitColors.Signal
                        active -> FitColors.Signal
                        isDone -> FitColors.Success
                        else -> FitColors.TextTertiary
                    }

                    FitCard(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = jump,
                        background = if (active) FitColors.SurfaceHigh else FitColors.Surface,
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            NumericText(
                                text = block.slots.firstOrNull()?.code ?: "—",
                                size = 14,
                                color = if (active || isSkipped) FitColors.Signal else FitColors.TextSecondary
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = block.typeLabel + " · " + block.slots.joinToString("/") { it.name },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (active) FitColors.TextPrimary else FitColors.TextSecondary,
                                    maxLines = 1
                                )
                                Spacer(Modifier.height(2.dp))
                                MicroLabel(
                                    text = "${block.roundsMin} 轮",
                                    color = FitColors.TextTertiary
                                )
                                Spacer(Modifier.height(6.dp))
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(FitColors.Hairline)
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth(fraction)
                                            .height(3.dp)
                                            .background(
                                                when {
                                                    isDone -> FitColors.Success
                                                    active -> FitColors.Signal
                                                    else -> FitColors.TextTertiary
                                                }
                                            )
                                    )
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelMedium,
                                color = statusColor
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (index > 0) {
                                CompactChip("上移") { onMoveBlock(block.id, -1) }
                            }
                            if (index < sessionBlocks.lastIndex) {
                                CompactChip("下移") { onMoveBlock(block.id, 1) }
                            }
                            Spacer(Modifier.weight(1f))
                            if (!isSkipped && !isDone) {
                                CompactChip("跳过整块", accent = true) { onSkipBlock(block.id) }
                            }
                        }
                    }
                    Spacer(Modifier.height(FitDimens.GapXs))
                }
                Spacer(Modifier.height(4.dp))
                GhostButton(
                    text = "将本次顺序与组数保存到模板",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onSyncToTemplate
                )
            }

            Spacer(Modifier.height(FitDimens.GapSm))
            Hairline()
            Spacer(Modifier.height(FitDimens.GapMd))
            SectionHeader(title = "跨日切换")
            Spacer(Modifier.height(FitDimens.GapXs))
            days.filter { it.id != currentDayId && it.totalSlots > 0 }.forEach { day ->
                FitCard(
                    modifier = Modifier.fillMaxWidth(),
                    background = FitColors.Surface,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Text(
                        text = day.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = FitColors.TextPrimary
                    )
                    Spacer(Modifier.height(2.dp))
                    MicroLabel(
                        text = "${day.totalBlocks} 块 · ${day.totalSlots} 动作",
                        color = FitColors.TextSecondary
                    )
                    Spacer(Modifier.height(FitDimens.GapSm))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostButton(
                            text = "挂起并切入",
                            modifier = Modifier.weight(1f),
                            onClick = { onSwitchDay(day.id, true) }
                        )
                        GhostButton(
                            text = "结束并新建",
                            modifier = Modifier.weight(1f),
                            onClick = { onSwitchDay(day.id, false) }
                        )
                    }
                }
                Spacer(Modifier.height(FitDimens.GapXs))
            }
            if (days.none { it.id != currentDayId && it.totalSlots > 0 }) {
                MicroLabel("暂无其它训练日可切换", color = FitColors.TextSecondary)
            }
            Spacer(Modifier.height(FitDimens.GapMd))
        }
    }
}

@Composable
private fun CompactChip(label: String, accent: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(FitDimens.SmallRadius))
            .background(if (accent) FitColors.Signal.copy(alpha = 0.14f) else FitColors.SurfaceTop)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (accent) FitColors.Signal else FitColors.TextSecondary
        )
    }
}
