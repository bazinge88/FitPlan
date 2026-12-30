package com.suyi.fit.ui.video

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.suyi.fit.ui.components.FitIcon
import com.suyi.fit.ui.components.FitTopBar
import com.suyi.fit.ui.components.GhostButton
import com.suyi.fit.ui.components.IconAction
import com.suyi.fit.ui.components.MicroLabel
import com.suyi.fit.ui.components.NumericText
import com.suyi.fit.ui.components.SignalButton
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.theme.FitDimens
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay

/**
 * CameraX 应用内静音录像弹窗：
 * - 不申请录音权限、不抢占蓝牙音乐 AudioFocus；
 * - 720p HD 私有目录本地落盘，兼顾姿态清晰度、功耗与发热量；
 * - 严格管理停止落盘态与页面关闭竞态，杜绝二次录像冲突或 0 字节损坏 MP4 传入播放器。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraRecorderSheet(
    exerciseName: String,
    onVideoRecorded: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    var saveToGallery by remember { mutableStateOf(false) }
    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }
    var isStopping by remember { mutableStateOf(false) }
    var recordingStartMs by remember { mutableLongStateOf(0L) }
    var elapsedSec by remember { mutableLongStateOf(0L) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val dismissed = remember { AtomicBoolean(false) }

    LaunchedEffect(activeRecording, isStopping) {
        if (activeRecording == null) {
            elapsedSec = 0L
            return@LaunchedEffect
        }
        while (activeRecording != null && !isStopping) {
            elapsedSec = ((System.currentTimeMillis() - recordingStartMs) / 1000L).coerceAtLeast(0L)
            delay(500L)
        }
    }

    fun cancelAndDismiss() {
        dismissed.set(true)
        runCatching { activeRecording?.stop() }
        onDismiss()
    }

    DisposableEffect(Unit) {
        onDispose {
            dismissed.set(true)
            runCatching { activeRecording?.stop() }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { cancelAndDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FitColors.Black
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FitDimens.ScreenPadding)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        ) {
            FitTopBar(
                title = "录制动作 · $exerciseName",
                actions = {
                    IconAction(FitIcon.CLOSE, "关闭录像", onClick = { cancelAndDismiss() })
                }
            )
            MicroLabel("建议将手机固定于侧面或斜前方，拍全完整躯干与关节 · 静音录制不打断音乐", color = FitColors.TextTertiary)
            Spacer(Modifier.height(FitDimens.GapSm))

            if (!hasPermission) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(260.dp)
                        .clip(RoundedCornerShape(FitDimens.CardRadius))
                        .background(FitColors.SurfaceHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
                        Text("需要相机权限以拍摄训练动作", color = FitColors.TextPrimary)
                        Spacer(Modifier.height(12.dp))
                        SignalButton("授予相机权限") {
                            permissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    }
                }
            } else {
                val previewView = remember { PreviewView(context) }
                DisposableEffect(lensFacing, lifecycleOwner) {
                    var effectDisposed = false
                    videoCapture = null
                    errorMsg = null
                    val future = ProcessCameraProvider.getInstance(context)
                    val executor = ContextCompat.getMainExecutor(context)
                    future.addListener({
                        if (effectDisposed || dismissed.get()) return@addListener
                        runCatching {
                            val provider = future.get()
                            val preview = Preview.Builder().build().also {
                                it.surfaceProvider = previewView.surfaceProvider
                            }
                            val recorder = Recorder.Builder()
                                .setQualitySelector(QualitySelector.from(Quality.HD))
                                .build()
                            val capture = VideoCapture.withOutput(recorder)
                            val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
                            provider.unbindAll()
                            provider.bindToLifecycle(lifecycleOwner, selector, preview, capture)
                            videoCapture = capture
                        }.onFailure { err ->
                            errorMsg = "相机初始化失败：${err.message ?: "硬件不可用"}"
                        }
                    }, executor)
                    onDispose {
                        effectDisposed = true
                        videoCapture = null
                        if (future.isDone) {
                            runCatching { future.get().unbindAll() }
                        }
                    }
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .aspectRatio(3f / 4f)
                        .clip(RoundedCornerShape(FitDimens.CardRadius))
                        .background(FitColors.Surface)
                ) {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.matchParentSize()
                    )
                    if (activeRecording != null) {
                        Row(
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(12.dp)
                                .clip(RoundedCornerShape(FitDimens.PillRadius))
                                .background(Color.Black.copy(alpha = 0.65f))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(FitColors.Danger)
                            )
                            Spacer(Modifier.size(6.dp))
                            NumericText(
                                text = String.format(java.util.Locale.US, "%02d:%02d", elapsedSec / 60, elapsedSec % 60),
                                size = 13,
                                color = Color.White
                            )
                        }
                    }
                }
            }

            errorMsg?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = FitColors.Danger)
            }

            Spacer(Modifier.height(FitDimens.GapMd))
            if (hasPermission) {
                val isRec = activeRecording != null
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(
                            checked = saveToGallery, onCheckedChange = { saveToGallery = it },
                            enabled = !isRec && !isStopping
                        )
                        Text("本次录完同时保存原视频到相册", style = MaterialTheme.typography.bodySmall, color = FitColors.TextPrimary)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GhostButton(
                        text = if (lensFacing == CameraSelector.LENS_FACING_BACK) "切前置镜头" else "切后置镜头",
                        enabled = !isRec && !isStopping,
                        modifier = Modifier.weight(1f)
                    ) {
                        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                            CameraSelector.LENS_FACING_FRONT
                        } else {
                            CameraSelector.LENS_FACING_BACK
                        }
                    }
                    val canTap = !isStopping && (isRec || videoCapture != null)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .clip(RoundedCornerShape(FitDimens.ControlRadius))
                            .background(
                                when {
                                    isStopping -> FitColors.SurfaceHigh
                                    isRec -> FitColors.Danger
                                    videoCapture == null -> FitColors.SurfaceHigh
                                    else -> FitColors.Signal
                                }
                            )
                            .clickable(enabled = canTap) {
                                if (isRec) {
                                    isStopping = true
                                    runCatching { activeRecording?.stop() }
                                } else {
                                    val capture = videoCapture ?: return@clickable
                                    errorMsg = null
                                    val dir = File(context.filesDir, "workout_videos").apply { mkdirs() }
                                    val file = File(dir, "fit_${System.currentTimeMillis()}.mp4")
                                    val options = FileOutputOptions.Builder(file).build()
                                    recordingStartMs = System.currentTimeMillis()
                                    runCatching {
                                        activeRecording = capture.output
                                            .prepareRecording(context, options)
                                            .start(ContextCompat.getMainExecutor(context)) { event ->
                                                if (event is VideoRecordEvent.Finalize) {
                                                    activeRecording = null
                                                    isStopping = false
                                                    if (dismissed.get()) {
                                                        runCatching { file.delete() }
                                                        return@start
                                                    }
                                                    if (event.hasError() || !file.exists() || file.length() <= 0L) {
                                                        runCatching { file.delete() }
                                                        errorMsg = "录像保存失败（错误码 ${event.error}），请重试"
                                                    } else {
                                                        onVideoRecorded(Uri.fromFile(file).toString(), saveToGallery)
                                                    }
                                                }
                                            }
                                    }.onFailure { err ->
                                        activeRecording = null
                                        isStopping = false
                                        runCatching { file.delete() }
                                        errorMsg = "无法启动录像：${err.message ?: "请稍后重试"}"
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = when {
                                isStopping -> "保存中..."
                                isRec -> "停止并分析"
                                videoCapture == null -> "准备镜头..."
                                else -> "开始录像"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = when {
                                isStopping || videoCapture == null -> FitColors.TextSecondary
                                isRec -> Color.White
                                else -> Color.Black
                            }
                        )
                    }
                }
            }
        }
    }
}
