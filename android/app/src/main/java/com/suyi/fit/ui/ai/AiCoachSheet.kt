package com.suyi.fit.ui.ai

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suyi.fit.ui.components.FitCard
import com.suyi.fit.ui.components.FitIcon
import com.suyi.fit.ui.components.FitTopBar
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.IconAction
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.SignalButton
import com.suyi.fit.ui.components.StepButton
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens

private val QUICK_PROMPTS = listOf(
    "我今天睡眠不好，帮我降低训练强度。",
    "今天只有30分钟，重新安排训练。",
    "最近卧推一直没有进步，帮我分析并调整。",
    "今天不想练当前首项动作，帮我找一个替代动作。",
    "根据近30天的实际表现，判断是否需要减量。若需要，请新建一个减量训练日模板。"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiCoachSheet(
    vm: AiCoachViewModel,
    recommendedDayId: String?,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    var readinessExpanded by remember { mutableStateOf(false) }
    var previewExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(recommendedDayId) {
        vm.open(recommendedDayId)
    }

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
                .padding(bottom = 16.dp)
        ) {
            FitTopBar(
                title = "AI 训练助手",
                actions = {
                    IconAction(FitIcon.SETTINGS, "AI 配置", onOpenSettings)
                    IconAction(FitIcon.CLOSE, "关闭", onDismiss)
                }
            )

            if (!ui.config.enabled || !ui.config.hasApiKey) {
                FitCard(background = FitColors.SurfaceHigh, contentPadding = PaddingValues(14.dp)) {
                    Text(
                        text = if (!ui.config.enabled) "AI 功能当前为关闭状态（默认离线）" else "尚未配置 API Key",
                        style = MaterialTheme.typography.titleSmall,
                        color = FitColors.Signal
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "需用户主动启用并填写兼容 OpenAI / DeepSeek 接口的凭据。离线记录与训练完全不受影响。",
                        style = MaterialTheme.typography.bodySmall,
                        color = FitColors.TextSecondary
                    )
                    Spacer(Modifier.height(10.dp))
                    SignalButton(
                        text = "前往设置配置 AI API",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onOpenSettings
                    )
                }
                Spacer(Modifier.height(FitDimens.GapMd))
            }

            // 1. 今日状态打卡（可折叠）
            FitCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { readinessExpanded = !readinessExpanded },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("今日身体状态", style = MaterialTheme.typography.titleSmall, color = FitColors.TextPrimary)
                        MicroLabel(
                            if (!ui.readinessConfirmed) "未填写 · 点击展开，默认值不会发送" else "睡眠 ${ui.readiness.sleepQuality}/5 · 疲劳 ${ui.readiness.fatigueLevel}/5 · ${ui.readiness.availableMinutes} 分钟",
                            color = FitColors.TextSecondary
                        )
                    }
                    FitIcon(
                        if (readinessExpanded) FitIcon.CHEVRON_DOWN else FitIcon.CHEVRON_RIGHT,
                        tint = FitColors.TextTertiary,
                        size = 16.dp
                    )
                }
                AnimatedVisibility(visible = readinessExpanded) {
                    Column(Modifier.padding(top = 10.dp)) {
                        Hairline()
                        Spacer(Modifier.height(8.dp))
                        if (!ui.readinessConfirmed) {
                            GhostButton("使用下方状态", enabled = !ui.loading, onClick = { vm.updateReadiness(ui.readiness) })
                        }
                        ReadinessStepper("睡眠质量", ui.readiness.sleepQuality, 1..5) {
                            vm.updateReadiness(ui.readiness.copy(sleepQuality = it))
                        }
                        Spacer(Modifier.height(6.dp))
                        ReadinessStepper("主观疲劳", ui.readiness.fatigueLevel, 1..5) {
                            vm.updateReadiness(ui.readiness.copy(fatigueLevel = it))
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("可用时间", style = MaterialTheme.typography.bodyMedium, color = FitColors.TextPrimary, modifier = Modifier.weight(1f))
                            StepButton("−") {
                                vm.updateReadiness(ui.readiness.copy(availableMinutes = (ui.readiness.availableMinutes - 15).coerceAtLeast(15)))
                            }
                            NumericText("${ui.readiness.availableMinutes}分", size = 14, color = FitColors.Signal, modifier = Modifier.width(56.dp), align = androidx.compose.ui.text.style.TextAlign.Center)
                            StepButton("+") {
                                vm.updateReadiness(ui.readiness.copy(availableMinutes = (ui.readiness.availableMinutes + 15).coerceAtMost(180)))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = ui.readiness.sorenessNote,
                            onValueChange = { vm.updateReadiness(ui.readiness.copy(sorenessNote = it.take(100))) },
                            singleLine = true,
                            label = { Text("酸痛/不适部位（可选）") },
                            colors = aiFieldColors(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            Spacer(Modifier.height(FitDimens.GapSm))

            // 2. 快捷提问 Chips
            MicroLabel("快捷指令", color = FitColors.TextTertiary)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QUICK_PROMPTS.forEach { preset ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(FitDimens.SmallRadius))
                            .background(FitColors.SurfaceHigh)
                            .clickable { vm.updatePrompt(preset) }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(preset, style = MaterialTheme.typography.bodySmall, color = FitColors.TextPrimary)
                    }
                }
            }

            Spacer(Modifier.height(FitDimens.GapSm))
            OutlinedTextField(
                enabled = !ui.loading,
                value = ui.prompt,
                onValueChange = vm::updatePrompt,
                label = { Text("告诉 AI 你今天的状态或调整目标") },
                minLines = 2,
                maxLines = 4,
                colors = aiFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(8.dp))
            // 3. 发送数据透明预览
            ui.preview?.let { preview ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(FitDimens.SmallRadius))
                        .background(FitColors.Surface)
                        .clickable { previewExpanded = !previewExpanded }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "查看将发送给模型的摘要（约 ${preview.approxTokens} tokens）",
                        style = MaterialTheme.typography.bodySmall,
                        color = FitColors.TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    FitIcon(
                        if (previewExpanded) FitIcon.CHEVRON_DOWN else FitIcon.CHEVRON_RIGHT,
                        tint = FitColors.TextTertiary,
                        size = 14.dp
                    )
                }
                AnimatedVisibility(visible = previewExpanded) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .clip(RoundedCornerShape(FitDimens.SmallRadius))
                            .background(FitColors.SurfaceHigh)
                            .padding(10.dp)
                    ) {
                        MicroLabel("包含模块：${preview.includedSections.joinToString(" · ")}", color = FitColors.Signal)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = preview.payloadText,
                            style = MaterialTheme.typography.bodySmall,
                            color = FitColors.TextSecondary
                        )
                    }
                }
            }

            Spacer(Modifier.height(FitDimens.GapSm))
            if (ui.preview == null && ui.error != null) {
                GhostButton("重新读取训练摘要", Modifier.fillMaxWidth(), onClick = { vm.refreshPreview() })
            }
            SignalButton(
                text = if (ui.loading) "正在处理…" else if (ui.preview == null && ui.error == null) "准备训练摘要…" else "生成训练调整建议",
                enabled = !ui.loading && ui.preview != null && ui.config.enabled && ui.config.hasApiKey && ui.prompt.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = { vm.submitQuery() }
            )

            ui.error?.let { err ->
                Spacer(Modifier.height(FitDimens.GapSm))
                FitCard(background = FitColors.SurfaceHigh, contentPadding = PaddingValues(12.dp)) {
                    Text(err, style = MaterialTheme.typography.bodySmall, color = FitColors.Danger)
                }
            }

            ui.message?.let { msg ->
                Spacer(Modifier.height(FitDimens.GapSm))
                FitCard(background = FitColors.SurfaceHigh, contentPadding = PaddingValues(12.dp)) {
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = FitColors.Success)
                }
            }

            // 4. AI 结构化建议 + 新旧计划 Diff 确认
            ui.suggestion?.let { suggestion ->
                Spacer(Modifier.height(FitDimens.GapMd))
                FitCard(background = FitColors.SurfaceHigh, contentPadding = PaddingValues(14.dp)) {
                    MicroLabel("AI 教练分析", color = FitColors.Signal)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = suggestion.proposal.explanation,
                        style = MaterialTheme.typography.bodyMedium,
                        color = FitColors.TextPrimary
                    )
                    if (suggestion.diffs.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Hairline()
                        Spacer(Modifier.height(10.dp))
                        MicroLabel("确认后修改长期模板，影响后续训练", color = FitColors.Success)
                        Spacer(Modifier.height(6.dp))
                        suggestion.diffs.forEach { diff ->
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clip(RoundedCornerShape(FitDimens.SmallRadius))
                                    .background(FitColors.Surface)
                                    .padding(10.dp)
                            ) {
                                Text(diff.scope, style = MaterialTheme.typography.labelMedium, color = FitColors.TextPrimary)
                                Text("原：${diff.before}", style = MaterialTheme.typography.bodySmall, color = FitColors.TextTertiary)
                                Text("新：${diff.after}", style = MaterialTheme.typography.bodySmall, color = FitColors.Signal, fontWeight = FontWeight.Medium)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GhostButton("暂不应用", Modifier.weight(1f), enabled = !ui.loading, onClick = vm::dismissSuggestion)
                            SignalButton("确认应用修改", Modifier.weight(1f), enabled = !ui.loading, onClick = vm::applySuggestion)
                        }
                    } else {
                        Spacer(Modifier.height(8.dp))
                        MicroLabel("本次仅提供分析建议，未涉及模板改动。", color = FitColors.TextTertiary)
                    }
                }
            }

            // 5. 撤回上次 AI 修改
            ui.latestRevision?.let { rev ->
                Spacer(Modifier.height(FitDimens.GapMd))
                FitCard(background = FitColors.Surface, contentPadding = PaddingValues(14.dp)) {
                    MicroLabel("最近已应用的 AI 修订", color = FitColors.TextTertiary)
                    Spacer(Modifier.height(4.dp))
                    Text(rev.promptSummary, style = MaterialTheme.typography.bodySmall, color = FitColors.TextPrimary)
                    if (rev.diffSummary.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(rev.diffSummary, style = MaterialTheme.typography.bodySmall, color = FitColors.TextSecondary, maxLines = 3)
                    }
                    Spacer(Modifier.height(8.dp))
                    GhostButton("撤回修改并恢复原计划", modifier = Modifier.fillMaxWidth(), enabled = !ui.loading, onClick = vm::revertLastRevision)
                }
            }
        }
    }
}

@Composable
private fun ReadinessStepper(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = FitColors.TextPrimary, modifier = Modifier.weight(1f))
        StepButton("−") { if (value > range.first) onChange(value - 1) }
        NumericText("$value/5", size = 14, color = FitColors.Signal, modifier = Modifier.width(48.dp), align = androidx.compose.ui.text.style.TextAlign.Center)
        StepButton("+") { if (value < range.last) onChange(value + 1) }
    }
}

@Composable
private fun aiFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = FitColors.Surface,
    unfocusedContainerColor = FitColors.Surface,
    focusedBorderColor = FitColors.Signal,
    unfocusedBorderColor = FitColors.Hairline,
    cursorColor = FitColors.Signal,
    focusedTextColor = FitColors.TextPrimary,
    unfocusedTextColor = FitColors.TextPrimary
)
