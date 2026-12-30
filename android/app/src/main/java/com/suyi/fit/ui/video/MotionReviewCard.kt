package com.suyi.fit.ui.video

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suyi.fit.domain.video.MotionAnalysisReport
import com.suyi.fit.domain.video.MotionCoach
import com.suyi.fit.domain.video.review
import com.suyi.fit.ui.components.FitCard
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.theme.FitColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun MotionReviewCard(
    vm: VideoAnalysisViewModel,
    ui: VideoAnalysisUiState,
    report: MotionAnalysisReport,
    onSeek: (Long) -> Unit,
    onOpenSettings: () -> Unit
) {
    val review = remember(report, ui.correctedRepCount) { report.review(ui.correctedRepCount) }
    val config by vm.aiConfig.collectAsStateWithLifecycle()
    val ready = config.enabled && config.hasApiKey && config.modelName.isNotBlank()
    val title = vm.resolveSaveExerciseName(ui)
    key(ui.analysisToken, report, title, ui.userNote, ui.correctedRepCount, config) {
        var preview by remember { mutableStateOf<String?>(null) }
        var response by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        var pending by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        FitCard(background = FitColors.Surface, contentPadding = PaddingValues(14.dp)) {
            MicroLabel("这组做得怎么样", color = FitColors.Signal)
            Spacer(Modifier.height(6.dp))
            Text(review.observation, style = MaterialTheme.typography.titleSmall, color = FitColors.TextPrimary)
            Spacer(Modifier.height(5.dp))
            Text(review.nextStep, style = MaterialTheme.typography.bodyMedium, color = FitColors.TextSecondary)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                review.replayMs?.let { ms ->
                    GhostButton("回看 ${formatSecMs(ms)}", Modifier.weight(1f)) { onSeek(ms) }
                }
                GhostButton(if (pending) "AI 复盘中…" else "请 AI 复盘", Modifier.weight(1f), enabled = !pending) {
                    preview = MotionCoach.summary(report, title, ui.correctedRepCount, ui.userNote)
                }
            }
            error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = FitColors.Danger)
            }
            response?.let {
                Spacer(Modifier.height(12.dp))
                MicroLabel("AI 复盘 · ${config.modelName}", color = FitColors.Signal)
                Spacer(Modifier.height(4.dp))
                SelectionContainer { Text(it, style = MaterialTheme.typography.bodyMedium, color = FitColors.TextPrimary) }
            }
        }
        preview?.let { payload ->
            AlertDialog(
                onDismissRequest = { preview = null },
                title = { Text("确认本次复盘内容") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(if (ready) "发送至 ${config.baseUrl} · ${config.modelName}" else "请先在设置中启用 AI 教练并配置模型。")
                        Spacer(Modifier.height(8.dp))
                        Text("仅发送以下文字和复盘要求，不上传视频、骨架或训练历史。可返回在备注里补充重量、体感或目标。")
                        Spacer(Modifier.height(12.dp))
                        SelectionContainer { Text(payload, style = MaterialTheme.typography.bodySmall) }
                    }
                },
                dismissButton = { TextButton(onClick = { preview = null }) { Text("返回") } },
                confirmButton = {
                    TextButton(onClick = {
                        preview = null
                        if (!ready) onOpenSettings()
                        else {
                            pending = true
                            error = null
                            response = null
                            scope.launch {
                                try {
                                    response = vm.requestReview(config, payload)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    error = if (e is IllegalStateException) e.message else "连接失败，请检查网络和 AI 接口配置。"
                                } finally {
                                    pending = false
                                }
                            }
                        }
                    }) { Text(if (ready) "确认发送" else "去设置") }
                }
            )
        }
    }
}

@Composable
internal fun SpeedTimeline(report: MotionAnalysisReport, durationMs: Long, positionMs: Long, onSeek: (Long) -> Unit) {
    val peak = report.peakSpeed ?: return
    val mean = report.meanSpeed?.roundToInt()
    val unit = report.speedUnit
    Spacer(Modifier.height(10.dp))
    Text(
        "${report.biometrics.primaryDriverLabel}  ·  均速 ${mean ?: "—"}  /  峰值 ${peak.roundToInt()} $unit",
        style = MaterialTheme.typography.labelMedium, color = FitColors.TextPrimary
    )
    Canvas(Modifier.fillMaxWidth().height(58.dp).pointerInput(durationMs) {
        detectTapGestures { point -> onSeek((durationMs * (point.x / size.width)).toLong()) }
    }) {
        fun x(t: Long) = size.width * (t.toFloat() / durationMs).coerceIn(0f, 1f)
        fun y(v: Double) = size.height * (0.94f - 0.86f * (v / peak.coerceAtLeast(1.0)).toFloat())
        drawLine(FitColors.Hairline, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 1.dp.toPx())
        for (rep in report.reps) {
            val lineColor = if (positionMs in rep.startMs..rep.endMs) FitColors.Signal else FitColors.TextSecondary
            val trace = rep.speedTrace
            for (i in 1 until trace.size) {
                val a = trace[i - 1]
                val b = trace[i]
                if (b.timestampMs - a.timestampMs > 300) continue
                drawLine(lineColor, Offset(x(a.timestampMs), y(a.speed)), Offset(x(b.timestampMs), y(b.speed)), 1.8.dp.toPx(), StrokeCap.Round)
            }
        }
        drawLine(FitColors.Signal, Offset(x(positionMs), 0f), Offset(x(positionMs), size.height), 1.dp.toPx())
    }
    Text(
        (if (report.biometrics.metricUnit == "°") "角度每秒变化多少度" else "每秒移动多少个躯干长度，100% 为一个躯干长度") +
            "。均速按完整往返计算，含停顿。点曲线可跳转，空白处未计入测速。",
        style = MaterialTheme.typography.bodySmall, color = FitColors.TextTertiary
    )
}
