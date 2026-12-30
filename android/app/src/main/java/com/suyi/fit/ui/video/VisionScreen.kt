package com.suyi.fit.ui.video

import android.content.Intent
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.webkit.MimeTypeMap
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suyi.fit.data.entity.SetVideoReportEntity
import com.suyi.fit.data.video.VideoReportRepository
import com.suyi.fit.domain.video.ExercisePattern
import com.suyi.fit.domain.video.MovementType
import com.suyi.fit.domain.video.PoseFrame
import com.suyi.fit.domain.video.PoseJoint
import com.suyi.fit.domain.video.MotionAnalysisReport
import com.suyi.fit.domain.video.sampleAt
import com.suyi.fit.domain.video.PrimarySubjectSelector
import com.suyi.fit.domain.video.SubjectSelectionResult
import com.suyi.fit.domain.video.TrackFrameSnapshot
import com.suyi.fit.ui.components.FitCard
import com.suyi.fit.ui.components.FitEmptyState
import com.suyi.fit.ui.components.FitIcon
import com.suyi.fit.ui.components.FitTopBar
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.Hairline
import com.suyi.fit.ui.components.IconAction
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.Pill
import com.suyi.fit.ui.components.SignalButton
import com.suyi.fit.ui.components.StatTile
import com.suyi.fit.ui.components.StepButton
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val SKELETON_EDGES = listOf(
    PoseJoint.LEFT_SHOULDER to PoseJoint.RIGHT_SHOULDER,
    PoseJoint.LEFT_SHOULDER to PoseJoint.LEFT_ELBOW,
    PoseJoint.LEFT_ELBOW to PoseJoint.LEFT_WRIST,
    PoseJoint.RIGHT_SHOULDER to PoseJoint.RIGHT_ELBOW,
    PoseJoint.RIGHT_ELBOW to PoseJoint.RIGHT_WRIST,
    PoseJoint.LEFT_SHOULDER to PoseJoint.LEFT_HIP,
    PoseJoint.RIGHT_SHOULDER to PoseJoint.RIGHT_HIP,
    PoseJoint.LEFT_HIP to PoseJoint.RIGHT_HIP,
    PoseJoint.LEFT_HIP to PoseJoint.LEFT_KNEE,
    PoseJoint.LEFT_KNEE to PoseJoint.LEFT_ANKLE,
    PoseJoint.RIGHT_HIP to PoseJoint.RIGHT_KNEE,
    PoseJoint.RIGHT_KNEE to PoseJoint.RIGHT_ANKLE,
    PoseJoint.LEFT_ANKLE to PoseJoint.LEFT_HEEL,
    PoseJoint.LEFT_ANKLE to PoseJoint.LEFT_FOOT_INDEX,
    PoseJoint.RIGHT_ANKLE to PoseJoint.RIGHT_HEEL,
    PoseJoint.RIGHT_ANKLE to PoseJoint.RIGHT_FOOT_INDEX
)

/**
 * 独立「视觉」主 Tab：
 * - 支持不绑定特定动作的自由录制/导入与全量历史报告库；
 * - 支持从训练/记录/洞察带 exerciseId 快捷跳入并支持“填入本组”回传；
 * - 集成高精度主体锁定（自动锁定 + 点击画面人物 / 候选主体条即时切换并毫秒级重算）；
 * - 展示通用运动分析框架的运动形态、主运动轴、对称度、一致性、等长保持与疲劳衰减指标。
 */
@Composable
fun VisionScreen(
    vm: VideoAnalysisViewModel,
    canApplyRepsToWorkout: Boolean,
    hasOriginReturn: Boolean,
    onApplyReps: ((Int) -> Unit)?,
    onReturnToOrigin: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val ui by vm.state.collectAsStateWithLifecycle()
    val target = ui.target
    var recorderOpen by remember { mutableStateOf(false) }

    val mediaSessionKey = Pair(ui.localVideoUri, ui.analysisToken)
    var playbackPosMs by remember(mediaSessionKey) { mutableLongStateOf(0L) }
    var seekRequestMs by remember(mediaSessionKey) { mutableStateOf<Long?>(null) }

    var exportToken by remember { mutableLongStateOf(-1L) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/*")) { destination ->
        if (destination != null && exportToken == ui.analysisToken) vm.exportVideo(destination)
    }

    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var playerY by remember { mutableIntStateOf(0) }
    fun replay(ms: Long) {
        seekRequestMs = ms
        scope.launch { scroll.animateScrollTo(playerY) }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            vm.analyzeVideo(uri.toString())
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = FitDimens.ScreenPadding)
            .padding(bottom = 24.dp)
    ) {
        FitTopBar(
            title = "视觉",
            subtitle = if (target.isFreeMode) {
                "本地分析 · 回看动作与速度"
            } else {
                "当前关联 · ${target.exerciseName}"
            },
            largeTitle = true,
            actions = {
                if (!target.isFreeMode) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(FitDimens.PillRadius))
                            .background(FitColors.SurfaceHigh)
                            .clickable(onClick = vm::switchToFreeMode)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "自由分析",
                            style = MaterialTheme.typography.labelMedium,
                            color = FitColors.TextSecondary
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                IconAction(FitIcon.SETTINGS, "设置", onOpenSettings)
            }
        )

        // 从训练/记录/洞察跳入时的轻量上下文返回栏
        if (!target.isFreeMode && (canApplyRepsToWorkout || hasOriginReturn)) {
            FitCard(
                background = FitColors.SurfaceHigh,
                borderColor = FitColors.Signal.copy(alpha = 0.35f),
                contentPadding = PaddingValues(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        MicroLabel(
                            text = if (canApplyRepsToWorkout) "训练组联动模式" else "动作关联模式",
                            color = FitColors.Signal
                        )
                        Text(
                            text = target.exerciseName,
                            style = MaterialTheme.typography.titleSmall,
                            color = FitColors.TextPrimary
                        )
                    }
                    val effectiveReps = ui.correctedRepCount ?: ui.report?.autoRepCount
                    if (canApplyRepsToWorkout && onApplyReps != null && effectiveReps != null && effectiveReps > 0) {
                        SignalButton(
                            text = "填入本组($effectiveReps)",
                            modifier = Modifier.width(132.dp)
                        ) {
                            onApplyReps(effectiveReps)
                        }
                    } else {
                        GhostButton(
                            text = "返回",
                            modifier = Modifier.width(76.dp),
                            onClick = onReturnToOrigin
                        )
                    }
                }
            }
            Spacer(Modifier.height(FitDimens.GapSm))
        }

        // 1. 录像 / 导入入口
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SignalButton("应用内录像", Modifier.weight(1f)) {
                recorderOpen = true
            }
            GhostButton("导入手机视频", Modifier.weight(1f)) {
                picker.launch(arrayOf("video/*"))
            }
        }

        Spacer(Modifier.height(FitDimens.GapSm))
        // 2. 分析模式选择（默认「自动通用」零配置驱动，可叠加具体动作语义插件并瞬时重算）
        MicroLabel("选择动作可帮助识别 · 切换后自动重算", color = FitColors.TextTertiary)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ExercisePattern.entries.forEach { pat ->
                val active = ui.pattern == pat
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(FitDimens.SmallRadius))
                        .background(if (active) FitColors.Signal.copy(alpha = 0.2f) else FitColors.SurfaceHigh)
                        .clickable { vm.setPattern(pat) }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = pat.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) FitColors.Signal else FitColors.TextSecondary
                    )
                }
            }
        }

        // 3. 分析进度
        if (ui.analyzing) {
            Spacer(Modifier.height(FitDimens.GapMd))
            FitCard(background = FitColors.SurfaceHigh, contentPadding = PaddingValues(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "正在端侧提取 3D 姿态与运动学 ${(ui.progress * 100).roundToInt()}%",
                        style = MaterialTheme.typography.titleSmall,
                        color = FitColors.Signal,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "取消",
                        style = MaterialTheme.typography.labelMedium,
                        color = FitColors.TextSecondary,
                        modifier = Modifier.clickable(onClick = vm::cancelAnalysis)
                    )
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { ui.progress },
                    color = FitColors.Signal,
                    trackColor = FitColors.Hairline,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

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

        // 4. 视频回放 + 多主体叠加框 + 点选锁定 + 慢放
        val videoUri = ui.localVideoUri
        if (!ui.analyzing && (videoUri != null || ui.frames.isNotEmpty())) {
            Spacer(Modifier.height(FitDimens.GapMd))
            Spacer(Modifier.onGloballyPositioned { playerY = it.positionInParent().y.roundToInt() })
            VideoPlayerWithSkeleton(
                videoUri = videoUri,
                sessionToken = ui.analysisToken,
                durationMs = ui.durationMs.coerceAtLeast(1L),
                frames = ui.frames,
                subjectSelection = ui.subjectSelection,
                report = ui.report,
                onSeek = { seekRequestMs = it },
                currentPosMs = playbackPosMs,
                seekRequestMs = seekRequestMs,
                onSeekHandled = { seekRequestMs = null },
                onPositionChanged = { playbackPosMs = it },
                onTapSubject = { ts, nx, ny -> vm.selectSubjectByTap(ts, nx, ny) }
            )

            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (ui.frames.isNotEmpty()) {
                    GhostButton(
                        if (ui.startFromMs == 0L) "从当前画面开始分析" else "撤销起点 ${formatSecMs(ui.startFromMs)}",
                        Modifier.weight(1f)
                    ) { vm.changeStart(if (ui.startFromMs > 0) 0 else playbackPosMs) }
                }
                if (videoUri != null) {
                    val source = Uri.parse(videoUri)
                    val gallery = source.scheme == "file" && Build.VERSION.SDK_INT >= 29
                    GhostButton(
                        when {
                            ui.exporting -> "正在保存…"
                            ui.exported -> "原视频已另存"
                            gallery -> "保存原视频到相册"
                            else -> "另存原视频"
                        }, Modifier.weight(1f), enabled = !ui.exporting && !ui.exported
                    ) {
                        if (gallery) vm.exportVideo()
                        else {
                            exportToken = ui.analysisToken
                            val type = runCatching { context.contentResolver.getType(source) }.getOrNull()
                            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: "mp4"
                            saveAs.launch("Fit_${System.currentTimeMillis()}.$ext")
                        }
                    }
                }
            }

            // 多候选主体切换条（检测到多人或镜面倒影时显示，支持一键切换或恢复自动锁定）
            val selection = ui.subjectSelection
            if (selection != null && selection.candidateCount > 1) {
                Spacer(Modifier.height(FitDimens.GapSm))
                SubjectLockBar(
                    selection = selection,
                    onSelectTrack = vm::lockSubject
                )
            }
        }

        // 5. 通用生物力学分析报告 + 人工修正 + 历史对比
        ui.report?.let { report ->
            val bio = report.biometrics
            val isIsometric = bio.movementType == MovementType.ISOMETRIC_HOLD
            val effectiveReps = ui.correctedRepCount ?: report.autoRepCount

            Spacer(Modifier.height(FitDimens.GapMd))
            MotionReviewCard(vm, ui, report, ::replay, onOpenSettings)
            Spacer(Modifier.height(FitDimens.GapSm))
            var details by remember(mediaSessionKey) { mutableStateOf(false) }
            GhostButton(
                if (details) "收起测量详情" else if (isIsometric) "查看保持详情" else "查看测量详情 · 自动识别 ${report.autoRepCount} 次",
                Modifier.fillMaxWidth()
            ) { details = !details }
            if (details) {
                Spacer(Modifier.height(FitDimens.GapSm))
                MeasurementDetails(ui, report)
            }

            // 人工修正与报告保存
            Spacer(Modifier.height(FitDimens.GapSm))
            FitCard(background = FitColors.SurfaceHigh, contentPadding = PaddingValues(14.dp)) {
                MicroLabel("人工修正与归档（自动识别 ${report.autoRepCount} 次）", color = FitColors.TextTertiary)
                if (target.isFreeMode) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = ui.customTitle,
                        onValueChange = vm::updateCustomTitle,
                        singleLine = true,
                        label = { Text("自定义动作名称（可选，如：平板支撑 / 壶铃摆荡）") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = FitColors.Surface,
                            unfocusedContainerColor = FitColors.Surface,
                            focusedBorderColor = FitColors.Signal,
                            unfocusedBorderColor = FitColors.Hairline,
                            cursorColor = FitColors.Signal,
                            focusedTextColor = FitColors.TextPrimary,
                            unfocusedTextColor = FitColors.TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "实际完成次数",
                        style = MaterialTheme.typography.titleSmall,
                        color = FitColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    StepButton("−") { vm.adjustCorrectedReps(-1) }
                    NumericText(
                        text = "${effectiveReps} 次",
                        size = 16,
                        color = FitColors.Signal,
                        modifier = Modifier.width(64.dp),
                        align = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    StepButton("+") { vm.adjustCorrectedReps(1) }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = ui.userNote,
                    onValueChange = vm::updateUserNote,
                    singleLine = true,
                    label = { Text("选填 · 重量、体感或目标，如 40 kg，最后两次吃力") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = FitColors.Surface,
                        unfocusedContainerColor = FitColors.Surface,
                        focusedBorderColor = FitColors.Signal,
                        unfocusedBorderColor = FitColors.Hairline,
                        cursorColor = FitColors.Signal,
                        focusedTextColor = FitColors.TextPrimary,
                        unfocusedTextColor = FitColors.TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (ui.savedReportId == null) {
                        SignalButton("保存分析报告", Modifier.weight(1f), onClick = vm::saveCurrentReport)
                    } else {
                        SignalButton("更新人工修正", Modifier.weight(1f), onClick = vm::updateSavedCorrection)
                    }
                    if (canApplyRepsToWorkout && onApplyReps != null) {
                        GhostButton("填入本组($effectiveReps)", Modifier.weight(1f)) {
                            onApplyReps(effectiveReps)
                        }
                    }
                }
                if (!ui.videoDeleted && ui.localVideoUri != null) {
                    Spacer(Modifier.height(8.dp))
                    GhostButton(
                        text = if (videoUri?.startsWith("file:") == true) "保留报告，移除应用内录像" else "保留报告，解除原视频关联",
                        enabled = !ui.exporting,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = vm::deleteOriginalVideoKeepReport
                    )
                }
            }

            // 逐次动作明细（点击跳转视频位置）
            if (report.reps.isNotEmpty()) {
                val (p1Label, p2Label) = bio.phaseLabels
                Spacer(Modifier.height(FitDimens.GapMd))
                MicroLabel("逐次动作明细（点击跳转对应时段）", color = FitColors.TextTertiary)
                Spacer(Modifier.height(6.dp))
                report.reps.forEach { rep ->
                    val turnLabel = if (rep.isPeakTurn) {
                        "峰值 ${rep.maxAngleDeg.roundToInt()}${bio.metricUnit}"
                    } else {
                        "折返 ${rep.minAngleDeg.roundToInt()}${bio.metricUnit}"
                    }
                    FitCard(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { replay(rep.startMs) },
                        background = FitColors.Surface,
                        contentPadding = PaddingValues(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            NumericText("#${rep.repIndex}", size = 14, color = FitColors.Signal)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                NumericText(
                                    text = "$p1Label ${formatSecMs(rep.eccentricMs)} · 停顿 ${formatSecMs(rep.pauseMs)} · $p2Label ${formatSecMs(rep.concentricMs)}",
                                    size = 13,
                                    color = FitColors.TextPrimary
                                )
                                rep.meanSpeed?.let { mean ->
                                    MicroLabel("${rep.side.orEmpty()}均速 ${mean.roundToInt()}${report.speedUnit} · 峰值 ${rep.speedTrace.maxOfOrNull { it.speed }?.roundToInt() ?: "—"}${report.speedUnit}", color = FitColors.Signal)
                                }
                                MicroLabel(
                                    text = "$turnLabel · 幅度 ${rep.romDeg.roundToInt()}${bio.metricUnit} · 置信度 ${(rep.confidence * 100).roundToInt()}%",
                                    color = FitColors.TextSecondary
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }

        // 6. 视觉分析历史库（自由模式下支持全量浏览 + 按动作筛选）
        Spacer(Modifier.height(FitDimens.GapMd))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            MicroLabel(
                text = if (target.isFreeMode) "全部视觉分析记录（${ui.historyReports.size}）" else "该动作历史视频报告",
                color = FitColors.TextTertiary
            )
        }
        Spacer(Modifier.height(6.dp))

        if (target.isFreeMode && ui.allHistoryReports.isNotEmpty()) {
            val distinctExercises = remember(ui.allHistoryReports) {
                ui.allHistoryReports
                    .map { it.exerciseId to if (it.exerciseId == VideoReportRepository.FREE_VISION_EXERCISE_ID) "自由分析" else it.exerciseName }
                    .distinctBy { it.first }
            }
            if (distinctExercises.size > 1) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChipBox(
                        label = "全部 (${ui.allHistoryReports.size})",
                        active = ui.historyFilterExerciseId == null,
                        onClick = { vm.setHistoryFilter(null) }
                    )
                    distinctExercises.forEach { (exId, exLabel) ->
                        FilterChipBox(
                            label = exLabel,
                            active = ui.historyFilterExerciseId == exId,
                            onClick = { vm.setHistoryFilter(exId) }
                        )
                    }
                }
            }
        }

        if (ui.historyReports.isEmpty()) {
            if (ui.report == null && !ui.analyzing) {
                FitEmptyState(
                    title = "还没有视觉分析记录",
                    subtitle = "录制或导入任意训练视频，端侧离线锁定主体并测算节奏、幅度与对称度",
                    icon = FitIcon.VIDEO
                )
            }
        } else {
            val fmt = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault()) }
            ui.historyReports.take(20).forEach { item ->
                val count = item.correctedRepCount ?: item.autoRepCount
                val active = item.id == ui.savedReportId
                val patternLabel = runCatching { ExercisePattern.valueOf(item.exercisePattern).label }
                    .getOrDefault(ExercisePattern.GENERAL.label)
                FitCard(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { vm.loadSavedReport(item) },
                    background = if (active) FitColors.SurfaceHigh else FitColors.Surface,
                    borderColor = if (active) FitColors.Signal.copy(alpha = 0.5f) else Color.Transparent,
                    contentPadding = PaddingValues(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "${item.exerciseName} · ${count}次",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (active) FitColors.Signal else FitColors.TextPrimary,
                                maxLines = 1
                            )
                            MicroLabel(
                                text = "${fmt.format(Instant.ofEpochMilli(item.createdAt))} · $patternLabel · 幅度 ${item.avgRomDeg?.roundToInt()?.toString() ?: "—"} · 置信 ${(item.avgConfidence * 100).roundToInt()}%" +
                                    if (item.videoDeleted) " · 仅骨架" else "",
                                color = FitColors.TextSecondary
                            )
                        }
                        IconAction(
                            icon = FitIcon.DELETE,
                            contentDescription = "删除报告",
                            onClick = { vm.deleteSavedReport(item.id) },
                            tint = FitColors.TextTertiary,
                            size = 38.dp
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }

    if (recorderOpen) {
        CameraRecorderSheet(
            exerciseName = if (target.isFreeMode) "自由动作分析" else target.exerciseName,
            onVideoRecorded = { uri, saveToGallery ->
                recorderOpen = false
                vm.analyzeVideo(uri)
                if (saveToGallery) vm.exportVideo()
            },
            onDismiss = { recorderOpen = false }
        )
    }
}

@Composable
private fun MeasurementDetails(ui: VideoAnalysisUiState, report: MotionAnalysisReport) {
    val bio = report.biometrics
    val isIsometric = bio.movementType == MovementType.ISOMETRIC_HOLD
    val effectiveReps = ui.correctedRepCount ?: report.autoRepCount
    val target = ui.target
    // 运动形态 & 主运动轴总览卡
    FitCard(background = FitColors.SurfaceHigh, contentPadding = PaddingValues(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Pill(text = bio.movementType.label, color = FitColors.Signal, filled = true)
            Text(
                text = bio.primaryDriverLabel,
                style = MaterialTheme.typography.titleSmall,
                color = FitColors.TextPrimary,
                modifier = Modifier.weight(1f)
            )
            ui.analysisElapsedMs?.let { ms ->
                val label = if (ms < 1000L) "${ms}ms" else String.format(java.util.Locale.US, "%.2fs", ms / 1000.0)
                MicroLabel(label, color = FitColors.TextTertiary)
            }
        }
        if (bio.activeRegions.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            MicroLabel(
                text = "观察到活动的部位：${bio.activeRegions.joinToString(" + ")}",
                color = FitColors.TextSecondary
            )
        }
    }
    Spacer(Modifier.height(FitDimens.GapSm))
    if (isIsometric) {
        Row(horizontalArrangement = Arrangement.spacedBy(FitDimens.GapSm)) {
            StatTile(
                label = "保持时长",
                value = formatSecMs(bio.isometricHoldMs),
                accent = FitColors.Signal,
                modifier = Modifier.weight(1f)
            )
            StatTile(
                label = "姿态稳定性",
                value = report.stabilityScore?.roundToInt()?.toString() ?: "未评估",
                unit = if (report.stabilityScore != null) "%" else "",
                accent = FitColors.Success,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(FitDimens.GapSm))
        Row(horizontalArrangement = Arrangement.spacedBy(FitDimens.GapSm)) {
            StatTile(
                label = "姿态漂移",
                value = bio.postureDriftDeg?.roundToInt()?.toString() ?: "—",
                unit = if (bio.postureDriftDeg != null) "°" else "",
                modifier = Modifier.weight(1f)
            )
            StatTile(
                label = "平均置信度",
                value = "${(report.avgConfidence * 100).roundToInt()}",
                unit = "%",
                accent = if (report.avgConfidence >= 0.55) FitColors.Success else FitColors.Danger,
                modifier = Modifier.weight(1f)
            )
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(FitDimens.GapSm)) {
            StatTile(
                label = "记录次数",
                value = effectiveReps.toString(),
                unit = "次",
                accent = FitColors.Signal,
                modifier = Modifier.weight(1f)
            )
            StatTile(
                label = "平均幅度",
                value = report.avgRomDeg?.roundToInt()?.toString() ?: "—",
                unit = if (report.avgRomDeg != null) bio.metricUnit else "",
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(FitDimens.GapSm))
        Row(horizontalArrangement = Arrangement.spacedBy(FitDimens.GapSm)) {
            StatTile(
                label = "轨迹稳定性",
                value = report.stabilityScore?.roundToInt()?.toString() ?: "未评估",
                unit = if (report.stabilityScore != null) "%" else "",
                modifier = Modifier.weight(1f)
            )
            StatTile(
                label = "平均置信度",
                value = "${(report.avgConfidence * 100).roundToInt()}",
                unit = "%",
                accent = if (report.avgConfidence >= 0.55) FitColors.Success else FitColors.Danger,
                modifier = Modifier.weight(1f)
            )
        }
        // 统一生物力学评估指标行（仅展示有充分置信度的真实指标，绝不伪造）
        val extraTiles = buildList {
            bio.romConsistencyScore?.let { add(Triple("幅度一致", it.roundToInt().toString(), "%")) }
            bio.bilateralSymmetryScore?.let { add(Triple("左右对称", it.roundToInt().toString(), "%")) }
            bio.tempoConsistencyScore?.let { add(Triple("节奏稳定", it.roundToInt().toString(), "%")) }
        }
        if (extraTiles.isNotEmpty()) {
            Spacer(Modifier.height(FitDimens.GapSm))
            Row(horizontalArrangement = Arrangement.spacedBy(FitDimens.GapSm)) {
                extraTiles.forEach { (label, value, unit) ->
                    StatTile(
                        label = label,
                        value = value,
                        unit = unit,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(FitDimens.GapSm))
    FitCard(background = FitColors.Surface, contentPadding = PaddingValues(14.dp)) {
        val (p1Label, p2Label) = bio.phaseLabels
        if (!isIsometric) {
            MicroLabel("节奏与阶段耗时（均值）", color = FitColors.TextTertiary)
            Spacer(Modifier.height(6.dp))
            NumericText(
                text = "$p1Label ${formatSecMs(report.avgEccentricMs)}  ·  停顿 ${formatSecMs(report.avgPauseMs)}  ·  $p2Label ${formatSecMs(report.avgConcentricMs)}",
                size = 14,
                color = FitColors.TextPrimary
            )
        }
        if (bio.biomechanicalCues.isNotEmpty()) {
            if (!isIsometric) {
                Spacer(Modifier.height(8.dp))
                Hairline()
                Spacer(Modifier.height(8.dp))
            }
            MicroLabel("生物力学观察", color = FitColors.Signal)
            Spacer(Modifier.height(4.dp))
            bio.biomechanicalCues.forEach { cue ->
                Text("• $cue", style = MaterialTheme.typography.bodySmall, color = FitColors.TextPrimary)
                Spacer(Modifier.height(2.dp))
            }
        }
        if (report.qualityWarnings.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Hairline()
            Spacer(Modifier.height(8.dp))
            report.qualityWarnings.forEach { warn ->
                Text("• $warn", style = MaterialTheme.typography.bodySmall, color = FitColors.TextSecondary)
                Spacer(Modifier.height(2.dp))
            }
        }
    }
    // 历史对比（同动作上一份报告）
    val priorReport = ui.historyReports.firstOrNull {
        !target.isFreeMode && ui.pattern != ExercisePattern.GENERAL &&
            it.id != ui.savedReportId && it.exerciseId == target.exerciseId && it.exercisePattern == ui.pattern.name
    }
    if (priorReport != null && !isIsometric) {
        Spacer(Modifier.height(FitDimens.GapSm))
        HistoryComparisonCard(
            currentReps = effectiveReps,
            currentRom = report.avgRomDeg,
            currentEccMs = report.avgEccentricMs,
            unit = bio.metricUnit,
            prior = priorReport
        )
    }
}

@Composable
private fun FilterChipBox(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(FitDimens.SmallRadius))
            .background(if (active) FitColors.Signal.copy(alpha = 0.2f) else FitColors.SurfaceHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) FitColors.Signal else FitColors.TextSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun SubjectLockBar(
    selection: SubjectSelectionResult,
    onSelectTrack: (Int?) -> Unit
) {
    FitCard(background = FitColors.Surface, contentPadding = PaddingValues(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            MicroLabel("主体目标锁定（检测到 ${selection.candidateCount} 个候选）", color = FitColors.Signal)
            MicroLabel("点画面人物也可切换", color = FitColors.TextTertiary)
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val autoActive = !selection.isManualLock
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(FitDimens.SmallRadius))
                    .background(if (autoActive) FitColors.Signal.copy(alpha = 0.2f) else FitColors.SurfaceHigh)
                    .border(
                        width = 1.dp,
                        color = if (autoActive) FitColors.Signal else Color.Transparent,
                        shape = RoundedCornerShape(FitDimens.SmallRadius)
                    )
                    .clickable { onSelectTrack(null) }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "自动锁定",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (autoActive) FitColors.Signal else FitColors.TextSecondary
                )
            }
            selection.tracks.forEach { track ->
                val selected = selection.selectedTrackId == track.trackId
                val badge = when {
                    track.isLikelyMirror -> "镜像?"
                    track.trackId == selection.autoRecommendedTrackId -> "推荐"
                    else -> track.roleLabel
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(FitDimens.SmallRadius))
                        .background(if (selected) FitColors.Signal.copy(alpha = 0.2f) else FitColors.SurfaceHigh)
                        .border(
                            width = 1.dp,
                            color = if (selected) FitColors.Signal else Color.Transparent,
                            shape = RoundedCornerShape(FitDimens.SmallRadius)
                        )
                        .clickable { onSelectTrack(track.trackId) }
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "#${track.trackId} $badge",
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            selected -> FitColors.Signal
                            track.isLikelyMirror -> FitColors.TextTertiary
                            else -> FitColors.TextPrimary
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoPlayerWithSkeleton(
    videoUri: String?,
    sessionToken: Long,
    durationMs: Long,
    frames: List<PoseFrame>,
    subjectSelection: SubjectSelectionResult?,
    report: MotionAnalysisReport?,
    onSeek: (Long) -> Unit,
    currentPosMs: Long,
    seekRequestMs: Long?,
    onSeekHandled: () -> Unit,
    onPositionChanged: (Long) -> Unit,
    onTapSubject: (timestampMs: Long, normX: Double, normY: Double) -> Boolean
) {
    val playerKey = Pair(videoUri, sessionToken)
    var playing by remember(playerKey) { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var showSkeleton by remember { mutableStateOf(true) }
    var mediaPlayer by remember(playerKey) { mutableStateOf<MediaPlayer?>(null) }
    var videoViewRef by remember(playerKey) { mutableStateOf<VideoView?>(null) }
    var prepared by remember(playerKey) { mutableStateOf(false) }
    var pendingSeekMs by remember(playerKey) { mutableStateOf<Long?>(null) }
    var playbackError by remember(playerKey) { mutableStateOf<String?>(null) }
    var videoWidth by remember(playerKey) { mutableIntStateOf(0) }
    var videoHeight by remember(playerKey) { mutableIntStateOf(0) }

    fun applySpeedIfPlaying(mp: MediaPlayer?, nextSpeed: Float, isCurrentlyPlaying: Boolean) {
        if (mp == null || !isCurrentlyPlaying) return
        runCatching {
            val params: PlaybackParams = mp.playbackParams
            params.speed = nextSpeed
            mp.playbackParams = params
        }
    }

    val hasPlayableVideo = videoUri != null && playbackError == null

    LaunchedEffect(seekRequestMs, prepared, hasPlayableVideo) {
        val req = seekRequestMs ?: return@LaunchedEffect
        val clamped = req.coerceIn(0L, durationMs)
        onPositionChanged(clamped)
        if (hasPlayableVideo) {
            val vv = videoViewRef
            if (vv != null && prepared) {
                runCatching { mediaPlayer?.seekTo(clamped, MediaPlayer.SEEK_CLOSEST) }
            } else {
                pendingSeekMs = clamped
            }
        }
        onSeekHandled()
    }

    val latestPos by androidx.compose.runtime.rememberUpdatedState(currentPosMs)
    LaunchedEffect(playing, hasPlayableVideo, videoViewRef, speed, durationMs) {
        if (!playing) return@LaunchedEffect
        if (hasPlayableVideo) {
            val vv = videoViewRef ?: return@LaunchedEffect
            while (playing) {
                val pos = runCatching { vv.currentPosition.toLong() }.getOrNull()
                if (pos != null && pos >= 0L) {
                    onPositionChanged(pos.coerceIn(0L, durationMs))
                }
                delay(33L)
            }
        } else {
            val safeDuration = durationMs.coerceAtLeast(1L)
            while (playing) {
                delay(33L)
                onPositionChanged((latestPos + (33f * speed).roundToInt().coerceAtLeast(1)) % safeDuration)
            }
        }
    }

    DisposableEffect(playerKey) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
            mediaPlayer = null
            videoViewRef = null
            prepared = false
        }
    }

    val nearestFrame = remember(frames, currentPosMs) {
        findNearestFrame(frames, currentPosMs)?.takeIf { abs(it.timestampMs - currentPosMs) <= 450L }
    }
    val candidateSnapshots = remember(subjectSelection, currentPosMs) {
        subjectSelection?.takeIf { it.candidateCount > 1 }?.let { PrimarySubjectSelector.findNearestSnapshots(it.frameSnapshots, currentPosMs) }
    }
    val activeRep = report?.reps?.firstOrNull { currentPosMs in it.startMs..it.endMs }
    val sample = activeRep?.sampleAt(currentPosMs)
    val metricUnit = report?.biometrics?.metricUnit.orEmpty()
    val liveMetric = sample?.value ?: if (nearestFrame != null && metricUnit != "s" && report?.reps.isNullOrEmpty()) {
        findNearestAngle(report?.angleSeries.orEmpty(), currentPosMs)
    } else null

    FitCard(background = FitColors.SurfaceHigh, contentPadding = PaddingValues(10.dp)) {
        val effectiveW = if (hasPlayableVideo) videoWidth else 0
        val effectiveH = if (hasPlayableVideo) videoHeight else 0
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(FitDimens.SmallRadius))
                .background(FitColors.Black)
                .pointerInput(subjectSelection, effectiveW, effectiveH) {
                    if (subjectSelection != null && subjectSelection.candidateCount > 1) {
                        detectTapGestures { offset ->
                            val rect = computeVideoFitRect(
                                containerWidth = size.width.toFloat(),
                                containerHeight = size.height.toFloat(),
                                videoWidth = effectiveW,
                                videoHeight = effectiveH
                            )
                            if (rect.width > 1f && rect.height > 1f) {
                                val nx = ((offset.x - rect.left) / rect.width).toDouble().coerceIn(0.0, 1.0)
                                val ny = ((offset.y - rect.top) / rect.height).toDouble().coerceIn(0.0, 1.0)
                                onTapSubject(latestPos, nx, ny)
                            }
                        }
                    }
                }
        ) {
            if (hasPlayableVideo) {
                key(playerKey) {
                    AndroidView(
                        factory = { ctx ->
                            val container = FrameLayout(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            }
                            val vv = VideoView(ctx).apply {
                                setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE)
                                setOnPreparedListener { mp ->
                                    mediaPlayer = mp
                                    prepared = true
                                    mp.isLooping = true
                                    runCatching { mp.setVolume(0f, 0f) }
                                    if (mp.videoWidth > 0 && mp.videoHeight > 0) {
                                        videoWidth = mp.videoWidth
                                        videoHeight = mp.videoHeight
                                    }
                                    mp.setOnVideoSizeChangedListener { _, vw, vh ->
                                        if (vw > 0 && vh > 0) {
                                            videoWidth = vw
                                            videoHeight = vh
                                        }
                                    }
                                    val targetSeek = (pendingSeekMs ?: 1L).toInt().coerceAtLeast(1)
                                    pendingSeekMs = null
                                    runCatching { mp.seekTo(targetSeek.toLong(), MediaPlayer.SEEK_CLOSEST) }
                                    if (playing) {
                                        applySpeedIfPlaying(mp, speed, isCurrentlyPlaying = true)
                                    }
                                }
                                setOnErrorListener { _, _, _ ->
                                    playing = false
                                    prepared = false
                                    mediaPlayer = null
                                    playbackError = "原视频暂不可播（文件已移动或权限失效），可继续回放骨架轨迹"
                                    true
                                }
                                setOnCompletionListener { playing = false }

                                val parsed = Uri.parse(videoUri)
                                if (parsed.scheme == "file") {
                                    val path = parsed.path
                                    if (path != null && File(path).exists()) {
                                        setVideoPath(path)
                                    } else {
                                        playbackError = "本地录像文件不存在，可继续回放骨架轨迹"
                                    }
                                } else {
                                    setVideoURI(parsed)
                                }
                            }
                            videoViewRef = vv
                            container.addView(
                                vv,
                                FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    Gravity.CENTER
                                )
                            )
                            container
                        },
                        onRelease = { container ->
                            val vv = container.getChildAt(0) as? VideoView
                            runCatching { vv?.stopPlayback() }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    MicroLabel(
                        text = playbackError ?: "原录像已删除 · 骨架时间轴回放",
                        color = FitColors.TextTertiary
                    )
                }
            }

            if (showSkeleton && (nearestFrame != null || !candidateSnapshots.isNullOrEmpty())) {
                SkeletonOverlay(
                    frame = nearestFrame,
                    candidates = candidateSnapshots.orEmpty(),
                    selectedTrackId = subjectSelection?.selectedTrackId,
                    showBoxes = (subjectSelection?.candidateCount ?: 0) > 1,
                    videoWidth = effectiveW,
                    videoHeight = effectiveH,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(FitDimens.SmallRadius))
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                NumericText(
                    text = buildString {
                        append(formatSecMs(currentPosMs))
                        if (liveMetric != null && metricUnit != "s") {
                            append(" · ${liveMetric.roundToInt()}$metricUnit")
                        }
                    },
                    size = 12,
                    color = FitColors.Signal
                )
            }

            if (report != null && report.reps.isNotEmpty()) {
                val label = when {
                    activeRep != null -> "第 ${activeRep.repIndex} 次 ${activeRep.side.orEmpty()}  ·  " +
                        (sample?.let { "${it.speed.roundToInt()} ${report.speedUnit}" } ?: "速度待确认")
                    currentPosMs < report.reps.first().startMs -> "准备中 · 从 ${formatSecMs(report.reps.first().startMs)} 起计"
                    currentPosMs > report.reps.last().endMs -> "本组结束"
                    else -> "间隔 · 不计速"
                }
                Text(label, style = MaterialTheme.typography.titleSmall, color = FitColors.Signal,
                    modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.76f), RoundedCornerShape(FitDimens.SmallRadius))
                        .padding(horizontal = 10.dp, vertical = 6.dp))
            }

            if (subjectSelection != null && subjectSelection.candidateCount > 1) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(FitDimens.SmallRadius))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    NumericText(
                        text = if (subjectSelection.isManualLock) {
                            "已锁 #${subjectSelection.selectedTrackId}"
                        } else {
                            "自动 #${subjectSelection.selectedTrackId}"
                        },
                        size = 11,
                        color = FitColors.TextPrimary
                    )
                }
            }
        }

        if (report != null) SpeedTimeline(report, durationMs, currentPosMs, onSeek)
        Spacer(Modifier.height(8.dp))
        Slider(
            value = currentPosMs.coerceIn(0L, durationMs).toFloat(),
            onValueChange = { next ->
                val target = next.toLong().coerceIn(0L, durationMs)
                onPositionChanged(target)
                if (hasPlayableVideo) {
                    val vv = videoViewRef
                    if (vv != null && prepared) {
                        runCatching { mediaPlayer?.seekTo(target, MediaPlayer.SEEK_CLOSEST) }
                    } else {
                        pendingSeekMs = target
                    }
                }
            },
            valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
            colors = SliderDefaults.colors(
                thumbColor = FitColors.Signal,
                activeTrackColor = FitColors.Signal,
                inactiveTrackColor = FitColors.Hairline
            )
        )

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (hasPlayableVideo || frames.isNotEmpty()) {
                GhostButton(
                    text = if (playing) "暂停" else "播放",
                    modifier = Modifier.weight(1f)
                ) {
                    if (hasPlayableVideo) {
                        val vv = videoViewRef ?: return@GhostButton
                        if (playing) {
                            runCatching { vv.pause() }
                            playing = false
                        } else {
                            runCatching {
                                vv.start()
                                applySpeedIfPlaying(mediaPlayer, speed, isCurrentlyPlaying = true)
                            }
                            playing = true
                        }
                    } else {
                        playing = !playing
                    }
                }
            }
            listOf(1f, 0.5f, 0.25f).forEach { sp ->
                val active = abs(speed - sp) < 0.01f
                Box(
                    modifier = Modifier
                        .height(44.dp)
                        .clip(RoundedCornerShape(FitDimens.SmallRadius))
                        .background(if (active) FitColors.Signal.copy(alpha = 0.2f) else FitColors.Surface)
                        .clickable {
                            speed = sp
                            applySpeedIfPlaying(mediaPlayer, sp, isCurrentlyPlaying = playing)
                        }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    NumericText(
                        text = if (sp == 1f) "1x" else "${sp}x",
                        size = 12,
                        color = if (active) FitColors.Signal else FitColors.TextSecondary
                    )
                }
            }
            Box(
                modifier = Modifier
                    .height(44.dp)
                    .clip(RoundedCornerShape(FitDimens.SmallRadius))
                    .background(if (showSkeleton) FitColors.Signal.copy(alpha = 0.2f) else FitColors.Surface)
                    .clickable { showSkeleton = !showSkeleton }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (showSkeleton) "骨架开" else "骨架关",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (showSkeleton) FitColors.Signal else FitColors.TextSecondary
                )
            }
        }
    }
}

/** O(log N) 二分查找最接近当前播放时间的骨架帧，避免 30fps 回放时逐帧线性扫描。 */
internal fun findNearestFrame(frames: List<PoseFrame>, targetMs: Long): PoseFrame? {
    if (frames.isEmpty()) return null
    if (frames.size == 1) return frames[0]
    var lo = 0
    var hi = frames.lastIndex
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (frames[mid].timestampMs < targetMs) lo = mid + 1 else hi = mid
    }
    if (lo == 0) return frames[0]
    val prev = frames[lo - 1]
    val cur = frames[lo]
    return if (abs(prev.timestampMs - targetMs) <= abs(cur.timestampMs - targetMs)) prev else cur
}

/** O(log N) 二分查找当前时间点的已平滑运动指标，零额外对象分配。 */
internal fun findNearestAngle(angleSeries: List<Pair<Long, Double>>, targetMs: Long): Double? {
    if (angleSeries.isEmpty()) return null
    if (angleSeries.size == 1) return angleSeries[0].second
    var lo = 0
    var hi = angleSeries.lastIndex
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (angleSeries[mid].first < targetMs) lo = mid + 1 else hi = mid
    }
    if (lo == 0) return angleSeries[0].second
    val prev = angleSeries[lo - 1]
    val cur = angleSeries[lo]
    return if (abs(prev.first - targetMs) <= abs(cur.first - targetMs)) prev.second else cur.second
}

internal fun computeVideoFitRect(
    containerWidth: Float,
    containerHeight: Float,
    videoWidth: Int,
    videoHeight: Int
): Rect {
    if (containerWidth <= 0f || containerHeight <= 0f) return Rect.Zero
    if (videoWidth <= 0 || videoHeight <= 0) return Rect(0f, 0f, containerWidth, containerHeight)
    val videoAspect = videoWidth.toFloat() / videoHeight.toFloat()
    val containerAspect = containerWidth / containerHeight
    return if (videoAspect > containerAspect) {
        val drawnH = containerWidth / videoAspect
        val top = (containerHeight - drawnH) / 2f
        Rect(0f, top, containerWidth, top + drawnH)
    } else {
        val drawnW = containerHeight * videoAspect
        val left = (containerWidth - drawnW) / 2f
        Rect(left, 0f, left + drawnW, containerHeight)
    }
}

@Composable
private fun SkeletonOverlay(
    frame: PoseFrame?,
    candidates: List<TrackFrameSnapshot>,
    selectedTrackId: Int?,
    showBoxes: Boolean,
    videoWidth: Int,
    videoHeight: Int,
    modifier: Modifier = Modifier
) {
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f) }
    Canvas(modifier) {
        val rect = computeVideoFitRect(size.width, size.height, videoWidth, videoHeight)

        // 先绘制非锁定候选主体（虚线框 + 暗色骨架，镜面倒影使用极弱灰红框提示）
        if (showBoxes && candidates.isNotEmpty()) {
            for (cand in candidates) {
                if (cand.trackId == selectedTrackId) continue
                val boxColor = if (cand.isLikelyMirror) {
                    FitColors.Danger.copy(alpha = 0.42f)
                } else {
                    Color.White.copy(alpha = 0.35f)
                }
                val left = rect.left + cand.box.left.toFloat() * rect.width
                val top = rect.top + cand.box.top.toFloat() * rect.height
                val w = (cand.box.width.toFloat() * rect.width).coerceAtLeast(8f)
                val h = (cand.box.height.toFloat() * rect.height).coerceAtLeast(8f)
                drawRect(
                    color = boxColor,
                    topLeft = Offset(left, top),
                    size = Size(w, h),
                    style = Stroke(width = 2.5f, pathEffect = dashEffect)
                )
                for ((aId, bId) in SKELETON_EDGES) {
                    val a = cand.points[aId] ?: continue
                    val b = cand.points[bId] ?: continue
                    if (a.confidence < 0.3f || b.confidence < 0.3f) continue
                    drawLine(
                        color = boxColor.copy(alpha = 0.45f),
                        start = Offset(rect.left + a.x * rect.width, rect.top + a.y * rect.height),
                        end = Offset(rect.left + b.x * rect.width, rect.top + b.y * rect.height),
                        strokeWidth = 3f,
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        // 若多人同框，为当前锁定主体绘制信号橙外框
        if (showBoxes && selectedTrackId != null) {
            val activeSnap = candidates.firstOrNull { it.trackId == selectedTrackId }
            if (activeSnap != null) {
                val left = rect.left + activeSnap.box.left.toFloat() * rect.width
                val top = rect.top + activeSnap.box.top.toFloat() * rect.height
                val w = (activeSnap.box.width.toFloat() * rect.width).coerceAtLeast(8f)
                val h = (activeSnap.box.height.toFloat() * rect.height).coerceAtLeast(8f)
                drawRect(
                    color = FitColors.Signal.copy(alpha = 0.78f),
                    topLeft = Offset(left, top),
                    size = Size(w, h),
                    style = Stroke(width = 3.5f)
                )
            }
        }

        // 主体高亮骨架
        val activePoints = frame?.points
            ?: candidates.firstOrNull { it.trackId == selectedTrackId }?.points
            ?: return@Canvas
        for ((aId, bId) in SKELETON_EDGES) {
            val a = activePoints[aId] ?: continue
            val b = activePoints[bId] ?: continue
            if (a.confidence < 0.3f || b.confidence < 0.3f) continue
            val lineColor = if (a.confidence >= 0.55f && b.confidence >= 0.55f) {
                FitColors.Signal
            } else {
                FitColors.TextTertiary
            }
            drawLine(
                color = lineColor,
                start = Offset(rect.left + a.x * rect.width, rect.top + a.y * rect.height),
                end = Offset(rect.left + b.x * rect.width, rect.top + b.y * rect.height),
                strokeWidth = 5f,
                cap = StrokeCap.Round
            )
        }
        for ((_, p) in activePoints) {
            if (p.confidence < 0.3f) continue
            drawCircle(
                color = if (p.confidence >= 0.55f) Color.White else FitColors.TextTertiary,
                radius = 7f,
                center = Offset(rect.left + p.x * rect.width, rect.top + p.y * rect.height)
            )
        }
    }
}

@Composable
private fun HistoryComparisonCard(
    currentReps: Int,
    currentRom: Double?,
    currentEccMs: Long?,
    unit: String,
    prior: SetVideoReportEntity
) {
    val priorReps = prior.correctedRepCount ?: prior.autoRepCount
    val repDelta = currentReps - priorReps
    val romDelta = if (currentRom != null && prior.avgRomDeg != null) (currentRom - prior.avgRomDeg).roundToInt() else null
    val eccDelta = if (currentEccMs != null && prior.avgEccentricMs != null) currentEccMs - prior.avgEccentricMs else null
    FitCard(background = FitColors.Surface, contentPadding = PaddingValues(14.dp)) {
        MicroLabel("与上次同类视频对比", color = FitColors.Signal)
        Spacer(Modifier.height(4.dp))
        NumericText(
            text = buildString {
                append("次数 ${if (repDelta >= 0) "+$repDelta" else "$repDelta"} 次")
                romDelta?.let { append("  ·  幅度 ${if (it >= 0) "+$it" else "$it"}$unit") }
                eccDelta?.let { append("  ·  离心 ${if (it >= 0) "+${formatSecMs(it)}" else "-${formatSecMs(-it)}"}") }
            },
            size = 13,
            color = FitColors.TextPrimary
        )
    }
}

internal fun formatSecMs(ms: Long?): String {
    if (ms == null) return "—"
    return String.format(java.util.Locale.US, "%.1fs", ms / 1000.0)
}
