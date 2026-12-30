package com.suyi.fit.ui.settings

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.suyi.fit.data.FitnessSettings
import com.suyi.fit.domain.PlateMath
import com.suyi.fit.ui.ai.AiCoachUiState
import com.suyi.fit.ui.components.FitCard
import com.suyi.fit.ui.components.FitIcon
import com.suyi.fit.ui.components.FitTopBar
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.IconAction
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.SegmentedControl
import com.suyi.fit.ui.components.SignalButton
import com.suyi.fit.ui.components.StepButton
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens
import com.suyi.fit.ui.theme.numericStyle
import kotlin.math.abs

private val BAR_CHIPS = listOf(15.0, 20.0, 25.0)
private val PLATE_CHOICES = listOf(25.0, 20.0, 15.0, 10.0, 5.0, 2.5, 1.25)
private const val PREVIEW_TOTAL_KG = 100.0

/**
 * 全局设置面板（收敛版）：
 * 训练偏好置顶；低频杠铃片配置默认折叠；数据操作改为简洁列表行；保留全部设置项。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    settings: FitnessSettings,
    aiState: AiCoachUiState,
    onUpdate: (FitnessSettings) -> Unit,
    onSaveAiConfig: (enabled: Boolean, baseUrl: String, model: String, pref: String, newKey: String?) -> Boolean,
    onClearAiKey: () -> Unit,
    onTestAiConnection: (baseUrl: String, typedKey: String, model: String) -> Unit,
    onFetchAiModels: (baseUrl: String, typedKey: String) -> Unit,
    onImportBackup: (Boolean) -> Unit,
    onExportBackup: () -> Unit,
    onExportMarkdown: () -> Unit,
    onDismiss: () -> Unit
) {
    var importDialogOpen by remember { mutableStateOf(false) }
    var platesExpanded by remember { mutableStateOf(false) }
    var aiExpanded by remember { mutableStateOf(false) }
    var aiEnabled by remember(aiState.config.enabled) { mutableStateOf(aiState.config.enabled) }
    var aiBaseUrl by remember(aiState.config.baseUrl) { mutableStateOf(aiState.config.baseUrl) }
    var aiModel by remember(aiState.config.modelName) { mutableStateOf(aiState.config.modelName) }
    var aiPref by remember(aiState.config.trainingPreference) { mutableStateOf(aiState.config.trainingPreference) }
    var aiApiKeyInput by remember { mutableStateOf("") }
    val preview = remember(settings.barWeightKg, settings.availablePlatesKg) {
        PlateMath.solve(PREVIEW_TOTAL_KG, settings.barWeightKg, settings.availablePlatesKg)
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
                .padding(bottom = 8.dp)
        ) {
            FitTopBar(
                title = "设置",
                actions = { IconAction(FitIcon.CLOSE, "关闭设置", onDismiss) }
            )

            // 1. 训练
            MicroLabel("训练", color = FitColors.TextTertiary)
            Spacer(Modifier.height(FitDimens.GapXs))
            FitCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "每周目标",
                        style = MaterialTheme.typography.titleMedium,
                        color = FitColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    StepButton("−") {
                        if (settings.weeklyGoal > 1) {
                            onUpdate(settings.copy(weeklyGoal = settings.weeklyGoal - 1))
                        }
                    }
                    NumericText(
                        text = settings.weeklyGoal.toString() + " 次",
                        size = 16,
                        color = FitColors.Signal,
                        modifier = Modifier.width(52.dp),
                        align = TextAlign.Center
                    )
                    StepButton("+") {
                        if (settings.weeklyGoal < 14) {
                            onUpdate(settings.copy(weeklyGoal = settings.weeklyGoal + 1))
                        }
                    }
                }
                Spacer(Modifier.height(FitDimens.GapSm))
                Hairline()
                Spacer(Modifier.height(FitDimens.GapSm))
                val context = androidx.compose.ui.platform.LocalContext.current
                val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                var diagnostics by remember {
                    mutableStateOf(com.suyi.fit.platform.NotificationDiagnostics.inspect(context))
                }
                var diagExpanded by remember { mutableStateOf(false) }
                androidx.compose.runtime.DisposableEffect(lifecycleOwner, settings.trainingNotification) {
                    val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                            diagnostics = com.suyi.fit.platform.NotificationDiagnostics.inspect(context)
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }
                val permission = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) onUpdate(settings.copy(trainingNotification = true))
                    else android.widget.Toast.makeText(context, "请在系统设置中允许 Fit 发送通知", android.widget.Toast.LENGTH_LONG).show()
                    diagnostics = com.suyi.fit.platform.NotificationDiagnostics.inspect(context)
                }
                SettingToggleRow(
                    label = "锁屏显示训练并允许打卡",
                    value = settings.trainingNotification,
                    onChange = { enable ->
                        val manager = context.getSystemService(android.app.NotificationManager::class.java)
                        when {
                            !enable -> onUpdate(settings.copy(trainingNotification = false))
                            manager.areNotificationsEnabled() -> onUpdate(settings.copy(trainingNotification = true))
                            android.os.Build.VERSION.SDK_INT >= 33 -> permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            else -> context.startActivity(com.suyi.fit.platform.NotificationDiagnostics.appNotificationSettingsIntent(context))
                        }
                        diagnostics = com.suyi.fit.platform.NotificationDiagnostics.inspect(context)
                    }
                )
                if (settings.trainingNotification || !diagnostics.isHealthy) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(FitDimens.SmallRadius))
                            .background(FitColors.SurfaceHigh)
                            .clickable {
                                diagnostics = com.suyi.fit.platform.NotificationDiagnostics.inspect(context)
                                diagExpanded = !diagExpanded
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .width(8.dp)
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (diagnostics.isHealthy) FitColors.Success else FitColors.Signal)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (diagnostics.isHealthy) "通知状态正常 · 点此查看详情" else "检测到锁屏显示可能受限 · 点此诊断",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (diagnostics.isHealthy) FitColors.TextSecondary else FitColors.Signal,
                            modifier = Modifier.weight(1f)
                        )
                        FitIcon(
                            icon = if (diagExpanded) FitIcon.CHEVRON_DOWN else FitIcon.CHEVRON_RIGHT,
                            tint = FitColors.TextTertiary,
                            size = 14.dp
                        )
                    }
                    AnimatedVisibility(visible = diagExpanded) {
                        Column(Modifier.padding(top = 8.dp)) {
                            diagnostics.summaryLines().forEach { line ->
                                Text(
                                    text = "• $line",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = FitColors.TextSecondary
                                )
                                Spacer(Modifier.height(2.dp))
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "OnePlus / ColorOS 建议：在渠道设置开启「锁屏通知」，并在电池设置设为「允许后台运行」。系统锁屏隐私设置请按需自行调整。",
                                style = MaterialTheme.typography.bodySmall,
                                color = FitColors.TextTertiary
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                SettingChip(label = "渠道设置", active = true) {
                                    runCatching {
                                        context.startActivity(com.suyi.fit.platform.NotificationDiagnostics.channelSettingsIntent(context))
                                    }
                                }
                                SettingChip(label = "应用通知", active = false) {
                                    runCatching {
                                        context.startActivity(com.suyi.fit.platform.NotificationDiagnostics.appNotificationSettingsIntent(context))
                                    }
                                }
                                SettingChip(label = "后台与电池", active = false) {
                                    runCatching {
                                        context.startActivity(com.suyi.fit.platform.NotificationDiagnostics.appDetailsIntent(context))
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(FitDimens.GapSm))
                Hairline()
                SettingToggleRow(
                    label = "默认常亮",
                    value = settings.keepScreenOnByDefault,
                    onChange = { onUpdate(settings.copy(keepScreenOnByDefault = it)) }
                )
                Spacer(Modifier.height(FitDimens.GapSm))
                Hairline()
                Spacer(Modifier.height(FitDimens.GapSm))
                SettingToggleRow(
                    label = "触觉反馈",
                    value = settings.hapticsEnabled,
                    onChange = { onUpdate(settings.copy(hapticsEnabled = it)) }
                )
            }

            Spacer(Modifier.height(FitDimens.GapMd))

            // 2. 杠铃片配置（默认折叠）
            MicroLabel("器械", color = FitColors.TextTertiary)
            Spacer(Modifier.height(FitDimens.GapXs))
            FitCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = FitDimens.CardPadding, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(FitDimens.TapTarget)
                        .clickable { platesExpanded = !platesExpanded },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "杠铃片配置",
                        style = MaterialTheme.typography.titleMedium,
                        color = FitColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "杆 " + formatKg(settings.barWeightKg) + "kg · " +
                            settings.availablePlatesKg.size + " 种片",
                        style = numericStyle(13),
                        color = FitColors.TextSecondary
                    )
                    Spacer(Modifier.width(6.dp))
                    FitIcon(
                        icon = if (platesExpanded) FitIcon.CHEVRON_DOWN else FitIcon.CHEVRON_RIGHT,
                        tint = FitColors.TextTertiary,
                        size = 16.dp
                    )
                }

                AnimatedVisibility(visible = platesExpanded) {
                    Column(Modifier.padding(bottom = 10.dp)) {
                        Hairline()
                        Spacer(Modifier.height(FitDimens.GapSm))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "杆重",
                                style = MaterialTheme.typography.titleSmall,
                                color = FitColors.TextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            NumericText(
                                text = formatKg(settings.barWeightKg) + " kg",
                                size = 16,
                                color = FitColors.Signal
                            )
                        }
                        Spacer(Modifier.height(FitDimens.GapXs))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BAR_CHIPS.forEach { kg ->
                                val active = abs(settings.barWeightKg - kg) < 0.01
                                SettingChip(
                                    label = formatKg(kg) + " kg",
                                    active = active,
                                    onClick = {
                                        if (!active) onUpdate(settings.copy(barWeightKg = kg))
                                    }
                                )
                            }
                            StepButton("−") {
                                onUpdate(settings.copy(barWeightKg = (settings.barWeightKg - 2.5).coerceAtLeast(0.0)))
                            }
                            StepButton("+") {
                                onUpdate(settings.copy(barWeightKg = (settings.barWeightKg + 2.5).coerceAtMost(50.0)))
                            }
                        }

                        Spacer(Modifier.height(FitDimens.GapSm))
                        Hairline()
                        Spacer(Modifier.height(FitDimens.GapSm))
                        Text(
                            text = "可用片组",
                            style = MaterialTheme.typography.titleSmall,
                            color = FitColors.TextPrimary
                        )
                        Spacer(Modifier.height(FitDimens.GapXs))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PLATE_CHOICES.forEach { plate ->
                                val active = settings.availablePlatesKg.any { abs(it - plate) < 0.01 }
                                SettingChip(
                                    label = formatKg(plate),
                                    active = active,
                                    onClick = {
                                        val next = if (active) {
                                            settings.availablePlatesKg.filter { abs(it - plate) >= 0.01 }
                                        } else {
                                            (settings.availablePlatesKg + plate).sortedDescending()
                                        }
                                        if (next.isNotEmpty()) {
                                            onUpdate(settings.copy(availablePlatesKg = next))
                                        }
                                    }
                                )
                            }
                        }
                        Spacer(Modifier.height(FitDimens.GapSm))
                        Hairline()
                        Spacer(Modifier.height(FitDimens.GapSm))
                        MicroLabel("100kg 装片预览", color = FitColors.TextTertiary)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = PlateMath.describe(preview),
                            style = numericStyle(15),
                            color = FitColors.Signal
                        )
                        if (!preview.feasible && preview.remainderKg > 0.0) {
                            Spacer(Modifier.height(2.dp))
                            MicroLabel(
                                text = "实装 " + formatKg(preview.achievedWeightKg) + "kg · 差额 " + formatKg(preview.remainderKg) + "kg",
                                color = FitColors.TextSecondary
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(FitDimens.GapMd))

            // 3. AI 智能训练助手（默认关闭，Keystore 加密存储）
            MicroLabel("智能助手（可选 · 默认关闭）", color = FitColors.TextTertiary)
            Spacer(Modifier.height(FitDimens.GapXs))
            FitCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = FitDimens.CardPadding, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(FitDimens.TapTarget)
                        .clickable { aiExpanded = !aiExpanded },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "AI 教练 API 配置",
                        style = MaterialTheme.typography.titleMedium,
                        color = FitColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (aiState.config.enabled) aiState.config.modelName.ifBlank { "已启用" } else "已关闭",
                        style = numericStyle(13),
                        color = if (aiState.config.enabled) FitColors.Signal else FitColors.TextSecondary
                    )
                    Spacer(Modifier.width(6.dp))
                    FitIcon(
                        icon = if (aiExpanded) FitIcon.CHEVRON_DOWN else FitIcon.CHEVRON_RIGHT,
                        tint = FitColors.TextTertiary,
                        size = 16.dp
                    )
                }

                AnimatedVisibility(visible = aiExpanded) {
                    Column(Modifier.padding(bottom = 12.dp)) {
                        Hairline()
                        Spacer(Modifier.height(FitDimens.GapSm))
                        SettingToggleRow(
                            label = "启用 AI 助手（保存后生效）",
                            value = aiEnabled,
                            onChange = { aiEnabled = it }
                        )
                        Spacer(Modifier.height(8.dp))
                        val fieldColors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = FitColors.SurfaceHigh,
                            unfocusedContainerColor = FitColors.SurfaceHigh,
                            focusedBorderColor = FitColors.Signal,
                            unfocusedBorderColor = FitColors.Hairline,
                            cursorColor = FitColors.Signal,
                            focusedTextColor = FitColors.TextPrimary,
                            unfocusedTextColor = FitColors.TextPrimary
                        )
                        OutlinedTextField(
                            value = aiBaseUrl,
                            onValueChange = { aiBaseUrl = it },
                            singleLine = true,
                            label = { Text("API Base URL（OpenAI Compatible）") },
                            placeholder = { Text("https://api.deepseek.com/v1") },
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = aiApiKeyInput,
                            onValueChange = { aiApiKeyInput = it },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            label = {
                                Text(if (aiState.config.hasApiKey) "API Key（已加密保存，留空不覆盖）" else "API Key")
                            },
                            placeholder = { Text("sk-...") },
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = aiModel,
                            onValueChange = { aiModel = it },
                            singleLine = true,
                            label = { Text("模型名称") },
                            placeholder = { Text("deepseek-chat / gpt-4o-mini") },
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (aiState.availableModels.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                aiState.availableModels.take(12).forEach { m ->
                                    SettingChip(label = m, active = aiModel == m) {
                                        aiModel = m
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = aiPref,
                            onValueChange = { aiPref = it.take(500) },
                            label = { Text("自定义训练偏好（目标 / 器材限制等）") },
                            minLines = 2,
                            maxLines = 3,
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GhostButton(
                                text = "获取模型",
                                modifier = Modifier.weight(1f),
                                enabled = !aiState.testingConnection && !aiState.loading,
                                onClick = { onFetchAiModels(aiBaseUrl, aiApiKeyInput) }
                            )
                            GhostButton(
                                text = if (aiState.testingConnection) "测试中…" else "连接测试",
                                modifier = Modifier.weight(1f),
                                enabled = !aiState.testingConnection && !aiState.loading,
                                onClick = { onTestAiConnection(aiBaseUrl, aiApiKeyInput, aiModel) }
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (aiState.config.hasApiKey) {
                                GhostButton(
                                    text = "清除 Key",
                                    enabled = !aiState.testingConnection && !aiState.loading,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        aiApiKeyInput = ""
                                        onClearAiKey()
                                    }
                                )
                            }
                            SignalButton(
                                text = "保存 AI 配置",
                                enabled = !aiState.testingConnection && !aiState.loading,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (onSaveAiConfig(aiEnabled, aiBaseUrl, aiModel, aiPref, aiApiKeyInput.takeIf { it.isNotBlank() })) {
                                        aiApiKeyInput = ""
                                    }
                                }
                            )
                        }
                        aiState.testStatus?.let { status ->
                            Spacer(Modifier.height(6.dp))
                            Text(status, style = MaterialTheme.typography.bodySmall, color = FitColors.Success)
                        }
                        aiState.error?.let { err ->
                            Spacer(Modifier.height(6.dp))
                            Text(err, style = MaterialTheme.typography.bodySmall, color = FitColors.Danger)
                        }
                    }
                }
            }

            Spacer(Modifier.height(FitDimens.GapMd))

            // 4. 数据
            MicroLabel("数据", color = FitColors.TextTertiary)
            Text("卸载或换机前请导出备份。文件为明文，请妥善保管。",
                style = MaterialTheme.typography.bodySmall, color = FitColors.TextSecondary)
            Spacer(Modifier.height(FitDimens.GapXs))
            FitCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = FitDimens.CardPadding, vertical = 4.dp)
            ) {
                SettingsActionRow(label = "导入备份", onClick = { importDialogOpen = true })
                Hairline()
                SettingsActionRow(label = "导出计划与记录（JSON）", onClick = onExportBackup)
                Hairline()
                SettingsActionRow(label = "导出 Markdown 日志", onClick = onExportMarkdown)
            }

            Spacer(Modifier.height(FitDimens.GapMd))
            Text(
                text = "Fit ${com.suyi.fit.BuildConfig.VERSION_NAME} · 数据仅保存在本机",
                style = MaterialTheme.typography.bodySmall,
                color = FitColors.TextTertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(FitDimens.GapMd))
            SignalButton(
                text = "完成",
                modifier = Modifier.fillMaxWidth(),
                onClick = onDismiss
            )
            Spacer(Modifier.height(FitDimens.GapMd))
        }
    }

    if (importDialogOpen) {
        AlertDialog(
            onDismissRequest = { importDialogOpen = false },
            containerColor = FitColors.SurfaceHigh,
            shape = RoundedCornerShape(FitDimens.CardRadius),
            title = { Text("导入备份", style = MaterialTheme.typography.titleLarge, color = FitColors.TextPrimary) },
            text = {
                Text(
                    text = "恢复模板会更新相同编号的计划和动作。仅合并记录会保留现有计划。已记录的组按编号去重，未完成的训练仅恢复历史。",
                    color = FitColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    importDialogOpen = false
                    onImportBackup(true)
                    onDismiss()
                }) { Text("覆盖恢复模板", color = FitColors.Signal) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        importDialogOpen = false
                        onImportBackup(false)
                        onDismiss()
                    }) { Text("仅合并记录", color = FitColors.TextPrimary) }
                    TextButton(onClick = { importDialogOpen = false }) {
                        Text("取消", color = FitColors.TextSecondary)
                    }
                }
            }
        )
    }
}

@Composable
private fun SettingToggleRow(
    label: String,
    value: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = FitColors.TextPrimary,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(FitDimens.GapSm))
        SegmentedControl(
            options = listOf("关", "开"),
            selectedIndex = if (value) 1 else 0,
            onSelect = { onChange(it == 1) },
            activeColor = if (value) FitColors.Signal else FitColors.SurfaceTop,
            modifier = Modifier.width(120.dp)
        )
    }
}

@Composable
private fun SettingsActionRow(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(FitDimens.TapTarget)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = FitColors.TextPrimary,
            modifier = Modifier.weight(1f)
        )
        FitIcon(FitIcon.CHEVRON_RIGHT, tint = FitColors.TextTertiary, size = 16.dp)
    }
}

@Composable
private fun SettingChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(48.dp)
            .clip(RoundedCornerShape(FitDimens.SmallRadius))
            .background(if (active) FitColors.Signal.copy(alpha = 0.16f) else FitColors.SurfaceHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = numericStyle(13),
            color = if (active) FitColors.Signal else FitColors.TextSecondary,
            maxLines = 1
        )
    }
}

private fun formatKg(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
