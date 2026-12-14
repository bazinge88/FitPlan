package com.suyi.fit.ui.workout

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.suyi.fit.domain.PlanDay
import com.suyi.fit.domain.fsm.BlockProgress
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.theme.FitColors

/**
 * 非线性切换抽屉：当日跳块 + 跨日切换（挂起 / 结束 二选一）。
 * 所有跳转都保留原块已完成组数，且可反复切换而不产生重复会话。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwitchBlockSheet(
    days: List<PlanDay>,
    currentDayId: String,
    currentBlockId: String?,
    progress: Map<String, BlockProgress>,
    onJumpBlock: (String) -> Unit,
    onSwitchDay: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val currentDay = days.firstOrNull { it.id == currentDayId }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FitColors.Black
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Text(
                text = "切换组合",
                style = androidx.compose.material3.MaterialTheme.typography.headlineMedium,
                color = FitColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            MicroLabel("当日跳块不丢进度；跨日切换需二选一")

            Spacer(Modifier.height(16.dp))
            MicroLabel("本日动作块", color = FitColors.TextSecondary)
            Spacer(Modifier.height(8.dp))
            currentDay?.blocks?.forEach { block ->
                val logged = progress[block.id]?.setsLogged ?: 0
                val active = block.id == currentBlockId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .border(
                            1.dp,
                            if (active) FitColors.Signal else FitColors.Hairline,
                            RoundedCornerShape(2.dp)
                        )
                        .clickable(enabled = !active) { onJumpBlock(block.id) }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NumericText(text = block.slots.firstOrNull()?.code ?: "—", size = 14, color = FitColors.Signal)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = block.typeLabel + " · " + block.slots.joinToString("/") { it.name },
                            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                            color = if (active) FitColors.TextPrimary else FitColors.TextSecondary,
                            maxLines = 1
                        )
                    }
                    MicroLabel(if (active) "进行中" else "已 " + logged + " 组")
                }
                Spacer(Modifier.height(8.dp))
            }

            Spacer(Modifier.height(12.dp))
            Hairline()
            Spacer(Modifier.height(16.dp))
            MicroLabel("跨日切换", color = FitColors.TextSecondary)
            Spacer(Modifier.height(8.dp))
            days.filter { it.id != currentDayId }.forEach { day ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(FitColors.Surface, RoundedCornerShape(2.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        text = day.title + " · " + day.subtitle,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = FitColors.TextPrimary
                    )
                    Spacer(Modifier.height(8.dp))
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
                Spacer(Modifier.height(8.dp))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
