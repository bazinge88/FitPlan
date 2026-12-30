package com.suyi.fit.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.suyi.fit.di.AppContainer
import com.suyi.fit.ui.ai.AiCoachSheet
import com.suyi.fit.ui.ai.AiCoachViewModel
import com.suyi.fit.ui.components.FitBottomNav
import com.suyi.fit.ui.components.FitIcon
import com.suyi.fit.ui.components.FitNavItem
import com.suyi.fit.ui.history.HistoryScreen
import com.suyi.fit.ui.history.HistoryViewModel
import com.suyi.fit.ui.insights.InsightsScreen
import com.suyi.fit.ui.insights.InsightsViewModel
import com.suyi.fit.ui.settings.SettingsSheet
import com.suyi.fit.ui.theme.FitColors
import com.suyi.fit.ui.video.VideoAnalysisTarget
import com.suyi.fit.ui.video.VideoAnalysisViewModel
import com.suyi.fit.ui.video.VisionScreen
import com.suyi.fit.ui.workout.TodayScreen
import com.suyi.fit.ui.workout.WorkoutViewModel
import java.time.LocalDate

private const val TAB_TRAIN = 0
private const val TAB_RECORDS = 1
private const val TAB_VISION = 2
private const val TAB_INSIGHTS = 3

/**
 * Fit 根壳：4 Tab 底部导航（训练 / 记录 / 视觉 / 洞察）+ 全局设置与 AI 教练面板。
 * 不引入 Navigation 库，仍是单 Activity + rememberSaveable 状态。
 */
@Composable
fun AppRoot(container: AppContainer, openTraining: Boolean, onOpened: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(TAB_TRAIN) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showAiCoach by rememberSaveable { mutableStateOf(false) }
    var visionReturnTab by rememberSaveable { mutableStateOf<Int?>(null) }
    var canApplyVideoToWorkout by rememberSaveable { mutableStateOf(false) }
    var appliedVideoReps by remember { mutableStateOf<Pair<String, Int>?>(null) }
    androidx.compose.runtime.LaunchedEffect(openTraining) {
        if (openTraining) {
            tab = TAB_TRAIN
            showSettings = false
            onOpened()
        }
    }
    var pendingOverwrite by rememberSaveable { mutableStateOf(false) }
    val navItems = remember {
        listOf(
            FitNavItem("训练", FitIcon.TODAY),
            FitNavItem("记录", FitIcon.HISTORY),
            FitNavItem("视觉", FitIcon.VIDEO),
            FitNavItem("洞察", FitIcon.INSIGHTS)
        )
    }

    val workoutViewModel: WorkoutViewModel =
        (androidx.compose.ui.platform.LocalContext.current.applicationContext as com.suyi.fit.FitApp).workout
    val historyViewModel: HistoryViewModel = viewModel(
        factory = viewModelFactory { initializer { HistoryViewModel(container) } }
    )
    val insightsViewModel: InsightsViewModel = viewModel(
        factory = viewModelFactory { initializer { InsightsViewModel(container) } }
    )
    val aiCoachViewModel: AiCoachViewModel = viewModel(
        factory = viewModelFactory { initializer { AiCoachViewModel(container) } }
    )
    val videoAnalysisViewModel: VideoAnalysisViewModel = viewModel(
        factory = viewModelFactory { initializer { VideoAnalysisViewModel(container) } }
    )
    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle()
    val aiState by aiCoachViewModel.state.collectAsStateWithLifecycle()
    val videoState by videoAnalysisViewModel.state.collectAsStateWithLifecycle()

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { tab = TAB_TRAIN; workoutViewModel.importFrom(it, pendingOverwrite) }
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri?.let { tab = TAB_TRAIN; workoutViewModel.exportTo(it) }
    }
    val markdownLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        uri?.let { tab = TAB_RECORDS; historyViewModel.exportMarkdownTo(it) }
    }

    fun openVisionWithContext(target: VideoAnalysisTarget, fromTab: Int, allowApplyReps: Boolean) {
        visionReturnTab = fromTab
        canApplyVideoToWorkout = allowApplyReps
        videoAnalysisViewModel.openFor(target)
        tab = TAB_VISION
    }

    val tabStates = rememberSaveableStateHolder()
    BackHandler(enabled = tab != TAB_TRAIN && !showSettings) {
        if (tab == TAB_VISION && visionReturnTab != null) {
            val dest = visionReturnTab ?: TAB_TRAIN
            visionReturnTab = null
            canApplyVideoToWorkout = false
            tab = dest
        } else {
            tab = TAB_TRAIN
        }
    }
    Scaffold(
        containerColor = FitColors.Background,
        bottomBar = {
            Box(Modifier.navigationBarsPadding()) {
                FitBottomNav(
                    items = navItems,
                    selectedIndex = tab,
                    onSelect = { next ->
                        if (next == TAB_VISION && tab != TAB_VISION) {
                            visionReturnTab = null
                            canApplyVideoToWorkout = false
                        }
                        tab = next
                    }
                )
            }
        }
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            AnimatedContent(
                targetState = tab,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(140)) },
                label = "rootTab"
            ) { current ->
                tabStates.SaveableStateProvider(current) {
                    when (current) {
                        TAB_TRAIN -> TodayScreen(
                            vm = workoutViewModel,
                            haptics = container.haptics,
                            appliedVideoReps = appliedVideoReps,
                            onConsumeAppliedVideoReps = { appliedVideoReps = null },
                            onOpenAi = { showAiCoach = true },
                            onOpenVideo = { target, _ ->
                                openVisionWithContext(target, fromTab = TAB_TRAIN, allowApplyReps = true)
                            },
                            onOpenSettings = { showSettings = true }
                        )
                        TAB_RECORDS -> HistoryScreen(
                            vm = historyViewModel,
                            haptics = container.haptics,
                            onOpenVideo = { target ->
                                openVisionWithContext(target, fromTab = TAB_RECORDS, allowApplyReps = false)
                            }
                        )
                        TAB_VISION -> VisionScreen(
                            vm = videoAnalysisViewModel,
                            canApplyRepsToWorkout = canApplyVideoToWorkout && !videoState.target.isFreeMode,
                            hasOriginReturn = visionReturnTab != null,
                            onApplyReps = if (canApplyVideoToWorkout && !videoState.target.isFreeMode) {
                                { counted ->
                                    appliedVideoReps = videoState.target.exerciseId to counted
                                    canApplyVideoToWorkout = false
                                    visionReturnTab = null
                                    tab = TAB_TRAIN
                                }
                            } else {
                                null
                            },
                            onReturnToOrigin = {
                                val dest = visionReturnTab ?: TAB_TRAIN
                                visionReturnTab = null
                                canApplyVideoToWorkout = false
                                tab = dest
                            },
                            onOpenSettings = { showSettings = true }
                        )
                        else -> InsightsScreen(
                            vm = insightsViewModel,
                            haptics = container.haptics,
                            onOpenVideo = { target ->
                                openVisionWithContext(target, fromTab = TAB_INSIGHTS, allowApplyReps = false)
                            },
                            onOpenSettings = { showSettings = true }
                        )
                    }
                }
            }
        }
    }

    if (showSettings) {
        SettingsSheet(
            settings = settings,
            aiState = aiState,
            onUpdate = { container.settingsRepository.update(it) },
            onSaveAiConfig = aiCoachViewModel::saveConfig,
            onClearAiKey = aiCoachViewModel::clearApiKey,
            onTestAiConnection = aiCoachViewModel::testConnection,
            onFetchAiModels = aiCoachViewModel::fetchModels,
            onImportBackup = { overwrite ->
                pendingOverwrite = overwrite
                importLauncher.launch(arrayOf("application/json", "text/plain"))
            },
            onExportBackup = {
                showSettings = false
                exportLauncher.launch("fit-backup-" + System.currentTimeMillis() + ".json")
            },
            onExportMarkdown = {
                showSettings = false
                markdownLauncher.launch("fit-log-" + LocalDate.now() + ".md")
            },
            onDismiss = { showSettings = false }
        )
    }

    if (showAiCoach) {
        val workout by workoutViewModel.state.collectAsStateWithLifecycle()
        AiCoachSheet(
            vm = aiCoachViewModel,
            recommendedDayId = workout.suggestion?.dayId,
            onOpenSettings = {
                showAiCoach = false
                showSettings = true
            },
            onDismiss = { showAiCoach = false }
        )
    }
}
