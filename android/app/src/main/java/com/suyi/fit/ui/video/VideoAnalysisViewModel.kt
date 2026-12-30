package com.suyi.fit.ui.video

import android.net.Uri
import com.suyi.fit.data.ai.AiConfig
import com.suyi.fit.domain.video.MotionCoach
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.suyi.fit.data.entity.SetVideoReportEntity
import com.suyi.fit.data.video.VideoReportRepository
import com.suyi.fit.di.AppContainer
import com.suyi.fit.domain.video.ExercisePattern
import com.suyi.fit.domain.video.MotionAnalysisReport
import com.suyi.fit.domain.video.MultiPoseFrame
import com.suyi.fit.domain.video.PoseFrame
import com.suyi.fit.domain.video.PoseMotionAnalyzer
import com.suyi.fit.domain.video.PrimarySubjectSelector
import com.suyi.fit.domain.video.SubjectSelectionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class VideoAnalysisTarget(
    val exerciseId: String,
    val exerciseName: String,
    val sessionId: String? = null,
    val loggedSetId: String? = null
) {
    val isFreeMode: Boolean
        get() = exerciseId == VideoReportRepository.FREE_VISION_EXERCISE_ID

    companion object {
        val FREE = VideoAnalysisTarget(
            exerciseId = VideoReportRepository.FREE_VISION_EXERCISE_ID,
            exerciseName = VideoReportRepository.FREE_VISION_DEFAULT_NAME
        )
    }
}

data class VideoAnalysisUiState(
    val target: VideoAnalysisTarget = VideoAnalysisTarget.FREE,
    val pattern: ExercisePattern = ExercisePattern.GENERAL,
    val customTitle: String = "",
    val localVideoUri: String? = null,
    val analysisToken: Long = 0L,
    val videoDeleted: Boolean = false,
    val durationMs: Long = 0L,
    val startFromMs: Long = 0L,
    val reportName: String? = null,
    val exporting: Boolean = false,
    val exported: Boolean = false,
    val analyzedFps: Double = 0.0,
    val analysisElapsedMs: Long? = null,
    val analyzing: Boolean = false,
    val progress: Float = 0f,
    val report: MotionAnalysisReport? = null,
    val frames: List<PoseFrame> = emptyList(),
    val subjectSelection: SubjectSelectionResult? = null,
    val lockedTrackId: Int? = null,
    val correctedRepCount: Int? = null,
    val userNote: String = "",
    val savedReportId: String? = null,
    val historyReports: List<SetVideoReportEntity> = emptyList(),
    val allHistoryReports: List<SetVideoReportEntity> = emptyList(),
    val historyFilterExerciseId: String? = null,
    val message: String? = null,
    val error: String? = null
)

class VideoAnalysisViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(VideoAnalysisUiState())
    val state: StateFlow<VideoAnalysisUiState> = _state.asStateFlow()

    val aiConfig = container.aiConfigRepository.config

    suspend fun requestReview(config: AiConfig, preview: String): String {
        check(config.enabled && config == aiConfig.value) { "请检查 AI 配置后重新预览" }
        val key = withContext(Dispatchers.IO) { container.aiConfigRepository.readApiKey() }
        check(!key.isNullOrBlank() && config == aiConfig.value) { "请在设置中检查 API Key" }
        return container.aiClient.completeText(
            config.baseUrl, key, config.modelName, MotionCoach.INSTRUCTIONS, preview
        ).getOrThrow()
    }

    fun exportVideo(destination: Uri? = null) {
        val ui = _state.value
        val source = ui.localVideoUri ?: return
        if (ui.exporting) return
        _state.update { it.copy(exporting = true, error = null, message = null) }
        viewModelScope.launch {
            val success = try {
                container.videoReportRepository.exportVideo(Uri.parse(source), destination)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { false }
            _state.update {
                if (it.analysisToken != ui.analysisToken || it.localVideoUri != source) it
                else it.copy(
                    exporting = false, exported = success,
                    message = if (success) if (destination == null) "原视频已保存到相册 · Movies/Fit" else "已另存原视频" else null,
                    error = if (!success) "视频另存失败，请检查可用空间和原视频读取权限" else it.error
                )
            }
        }
    }

    private var analyzeJob: Job? = null
    private var exerciseHistoryJob: Job? = null
    private var allHistoryJob: Job? = null
    private var tokenSeq: Long = 0L

    // 缓存当前视频已提取的多人关键点，切换动作分析模式或点选锁定候选主体时 <2ms 瞬时重算
    private var cachedVideoUri: String? = null
    private var cachedMultiFrames: List<MultiPoseFrame> = emptyList()

    init {
        observeAllHistory()
    }

    private fun observeAllHistory() {
        allHistoryJob?.cancel()
        allHistoryJob = viewModelScope.launch {
            container.videoReportRepository.observeAll(limit = 100).collectLatest { list ->
                _state.update { ui ->
                    val filtered = if (ui.target.isFreeMode) {
                        filterReports(list, ui.historyFilterExerciseId)
                    } else {
                        ui.historyReports
                    }
                    ui.copy(allHistoryReports = list, historyReports = filtered)
                }
            }
        }
    }

    private fun filterReports(
        all: List<SetVideoReportEntity>,
        exerciseIdFilter: String?
    ): List<SetVideoReportEntity> = if (exerciseIdFilter == null) {
        all
    } else {
        all.filter { it.exerciseId == exerciseIdFilter }
    }

    fun openFor(target: VideoAnalysisTarget) {
        analyzeJob?.cancel()
        exerciseHistoryJob?.cancel()
        cachedVideoUri = null
        cachedMultiFrames = emptyList()
        val pattern = if (target.isFreeMode) {
            ExercisePattern.GENERAL
        } else {
            ExercisePattern.infer(target.exerciseId, target.exerciseName)
        }
        val currentAll = _state.value.allHistoryReports
        _state.value = VideoAnalysisUiState(
            target = target,
            pattern = pattern,
            allHistoryReports = currentAll,
            historyReports = if (target.isFreeMode) currentAll else emptyList()
        )
        if (!target.isFreeMode) {
            exerciseHistoryJob = viewModelScope.launch {
                container.videoReportRepository.observeForExercise(target.exerciseId).collectLatest { list ->
                    _state.update { it.copy(historyReports = list) }
                }
            }
        }
    }

    fun switchToFreeMode() {
        openFor(VideoAnalysisTarget.FREE)
    }

    fun close() {
        switchToFreeMode()
    }

    fun setHistoryFilter(exerciseId: String?) {
        _state.update { ui ->
            ui.copy(
                historyFilterExerciseId = exerciseId,
                historyReports = if (ui.target.isFreeMode) {
                    filterReports(ui.allHistoryReports, exerciseId)
                } else {
                    ui.historyReports
                }
            )
        }
    }

    fun updateCustomTitle(title: String) {
        _state.update { it.copy(customTitle = title.take(40)) }
    }

    fun changeStart(ms: Long) {
        val ui = _state.value
        if (ui.analyzing || ui.frames.isEmpty()) return
        analyzeJob?.cancel()
        val start = ms.coerceIn(0, ui.durationMs)
        analyzeJob = viewModelScope.launch {
            val report = withContext(Dispatchers.Default) {
                PoseMotionAnalyzer.analyze(ui.pattern, ui.frames.dropWhile { it.timestampMs < start })
            }
            _state.update {
                it.copy(startFromMs = start, report = report, correctedRepCount = report.autoRepCount,
                    savedReportId = null, analysisElapsedMs = null, message = null)
            }
        }
    }

    fun setPattern(pattern: ExercisePattern) {
        val current = _state.value
        if (current.pattern == pattern && current.report != null) return
        _state.update { it.copy(pattern = pattern) }

        // 若正在解码/提取关键点，无需打断；提取完成后会自动按最新 pattern 结算
        if (current.analyzing) return

        val uri = current.localVideoUri
        val cached = cachedMultiFrames
        if (uri != null && uri == cachedVideoUri && cached.isNotEmpty()) {
            recomputeFromCachedMultiFrames(pattern = pattern, lockedTrackId = current.lockedTrackId)
            return
        }

        // 已加载的历史报告或仅剩骨架时间轴时，直接用当前骨架帧毫秒级重算
        if (current.frames.isNotEmpty()) {
            analyzeJob?.cancel()
            analyzeJob = viewModelScope.launch {
                val startNs = System.nanoTime()
                val recomputed = withContext(Dispatchers.Default) {
                    PoseMotionAnalyzer.analyze(pattern, current.frames.dropWhile { it.timestampMs < current.startFromMs })
                }
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                _state.update {
                    it.copy(
                        pattern = pattern,
                        report = recomputed,
                        savedReportId = null,
                        correctedRepCount = recomputed.autoRepCount,
                        analysisElapsedMs = elapsedMs,
                        message = null,
                        error = null
                    )
                }
            }
            return
        }

        if (uri != null) {
            analyzeVideo(uri, pattern)
        }
    }

    /** 手动锁定或恢复自动锁定目标主体（trackId = null 表示恢复自动优选），毫秒级重算整组报告。 */
    fun lockSubject(trackId: Int?) {
        val current = _state.value
        if (current.analyzing) return
        if (cachedMultiFrames.isEmpty()) return
        if (current.lockedTrackId == trackId && current.report != null) return
        container.haptics.tick()
        recomputeFromCachedMultiFrames(pattern = current.pattern, lockedTrackId = trackId)
    }

    /** 用户在视频画面上点击某个候选人物框，命中后立即强锁定并重算。 */
    fun selectSubjectByTap(timestampMs: Long, normX: Double, normY: Double): Boolean {
        val selection = _state.value.subjectSelection ?: return false
        if (cachedMultiFrames.isEmpty() || selection.candidateCount <= 1) return false
        val hitTrackId = PrimarySubjectSelector.hitTestTrack(
            frameSnapshots = selection.frameSnapshots,
            timestampMs = timestampMs,
            normX = normX,
            normY = normY
        ) ?: return false
        if (hitTrackId == selection.selectedTrackId && selection.isManualLock) return true
        lockSubject(hitTrackId)
        return true
    }

    private fun recomputeFromCachedMultiFrames(pattern: ExercisePattern, lockedTrackId: Int?) {
        val current = _state.value
        val cached = cachedMultiFrames
        if (cached.isEmpty()) return
        analyzeJob?.cancel()
        analyzeJob = viewModelScope.launch {
            val startNs = System.nanoTime()
            val result = container.videoAnalyzer.reanalyzeMultiFrames(
                pattern = pattern,
                multiFrames = cached,
                durationMs = current.durationMs,
                analyzedFps = current.analyzedFps,
                lockedTrackId = lockedTrackId,
                startFromMs = current.startFromMs
            )
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            _state.update {
                it.copy(
                    pattern = pattern,
                    report = result.report,
                    frames = result.frames,
                    subjectSelection = result.subjectSelection,
                    lockedTrackId = if (result.subjectSelection?.isManualLock == true) result.subjectSelection.selectedTrackId else null,
                    correctedRepCount = result.report.autoRepCount,
                    analysisElapsedMs = elapsedMs,
                    savedReportId = null,
                    message = if (lockedTrackId != null) "已锁定主体 #$lockedTrackId 并重算" else null,
                    error = null
                )
            }
        }
    }

    fun analyzeVideo(uri: String, patternOverride: ExercisePattern? = null) {
        val target = _state.value.target
        val initialPattern = patternOverride ?: _state.value.pattern
        val nextToken = ++tokenSeq
        analyzeJob?.cancel()
        cachedVideoUri = null
        cachedMultiFrames = emptyList()

        analyzeJob = viewModelScope.launch {
            val startNs = System.nanoTime()
            _state.update {
                it.copy(
                    pattern = initialPattern,
                    localVideoUri = uri,
                    analysisToken = nextToken,
                    videoDeleted = false,
                    durationMs = 0L,
                    startFromMs = 0L,
                    reportName = null,
                    exported = false,
                    exporting = false,
                    customTitle = "",
                    analyzedFps = 0.0,
                    analysisElapsedMs = null,
                    analyzing = true,
                    progress = 0f,
                    report = null,
                    frames = emptyList(),
                    subjectSelection = null,
                    lockedTrackId = null,
                    error = null,
                    message = null,
                    savedReportId = null,
                    correctedRepCount = null,
                    userNote = ""
                )
            }
            try {
                val extracted = container.videoAnalyzer.analyzeDetailed(
                    exerciseId = target.exerciseId,
                    exerciseName = target.exerciseName,
                    localVideoUri = uri,
                    patternOverride = initialPattern,
                    onProgress = { p -> _state.update { it.copy(progress = p) } }
                )
                cachedVideoUri = uri
                cachedMultiFrames = extracted.multiFrames

                val finalPattern = _state.value.pattern
                val finalResult = if (finalPattern != extracted.report.pattern && extracted.multiFrames.isNotEmpty()) {
                    container.videoAnalyzer.reanalyzeMultiFrames(
                        pattern = finalPattern,
                        multiFrames = extracted.multiFrames,
                        durationMs = extracted.durationMs,
                        analyzedFps = extracted.analyzedFps,
                        lockedTrackId = null
                    )
                } else {
                    extracted
                }
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                container.haptics.confirm()
                _state.update {
                    it.copy(
                        analyzing = false,
                        progress = 1f,
                        durationMs = finalResult.durationMs,
                        analyzedFps = finalResult.analyzedFps,
                        analysisElapsedMs = elapsedMs,
                        report = finalResult.report,
                        frames = finalResult.frames,
                        subjectSelection = finalResult.subjectSelection,
                        lockedTrackId = null,
                        correctedRepCount = finalResult.report.autoRepCount
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                _state.update {
                    it.copy(
                        analyzing = false,
                        error = "视频分析失败：${err.message ?: "格式不支持或读取失败"}"
                    )
                }
            }
        }
    }

    fun cancelAnalysis() {
        analyzeJob?.cancel()
        _state.update {
            it.copy(
                analyzing = false,
                progress = 0f,
                error = null,
                message = "已取消分析"
            )
        }
    }

    fun adjustCorrectedReps(delta: Int) {
        _state.update { ui ->
            val base = ui.correctedRepCount ?: ui.report?.autoRepCount ?: 0
            ui.copy(correctedRepCount = (base + delta).coerceIn(0, 999))
        }
        container.haptics.tick()
    }

    fun updateUserNote(note: String) {
        _state.update { it.copy(userNote = note.take(200)) }
    }

    fun resolveSaveExerciseName(ui: VideoAnalysisUiState): String {
        if (!ui.target.isFreeMode) return ui.target.exerciseName
        val custom = ui.customTitle.trim()
        if (custom.isNotEmpty()) return custom
        ui.reportName?.let { return it }
        if (ui.pattern != ExercisePattern.GENERAL) return ui.pattern.label
        val driver = ui.report?.biometrics?.primaryDriverLabel?.takeIf { it.isNotBlank() }
        return if (driver != null) "自由分析 · $driver" else VideoReportRepository.FREE_VISION_DEFAULT_NAME
    }

    fun saveCurrentReport() {
        val ui = _state.value
        val report = ui.report ?: return
        viewModelScope.launch {
            val saved = container.videoReportRepository.saveReport(
                sessionId = ui.target.sessionId,
                loggedSetId = ui.target.loggedSetId,
                exerciseId = ui.target.exerciseId,
                exerciseName = resolveSaveExerciseName(ui),
                localVideoUri = if (ui.videoDeleted) null else ui.localVideoUri,
                durationMs = ui.durationMs,
                analyzedFps = ui.analyzedFps,
                report = report,
                frames = ui.frames.dropWhile { it.timestampMs < ui.startFromMs },
                correctedRepCount = ui.correctedRepCount,
                userNote = ui.userNote
            )
            container.haptics.confirm()
            _state.update {
                it.copy(
                    savedReportId = saved.id,
                    message = "动作分析报告已保存（可对比历史记录）"
                )
            }
        }
    }

    fun updateSavedCorrection() {
        val ui = _state.value
        val id = ui.savedReportId ?: return
        viewModelScope.launch {
            container.videoReportRepository.updateCorrection(id, ui.correctedRepCount, ui.userNote)
            container.haptics.tick()
            _state.update { it.copy(message = "已保存人工修正结果") }
        }
    }

    fun deleteOriginalVideoKeepReport() {
        val ui = _state.value
        viewModelScope.launch {
            val id = ui.savedReportId ?: run {
                val report = ui.report ?: return@launch
                container.videoReportRepository.saveReport(
                    sessionId = ui.target.sessionId,
                    loggedSetId = ui.target.loggedSetId,
                    exerciseId = ui.target.exerciseId,
                    exerciseName = resolveSaveExerciseName(ui),
                    localVideoUri = ui.localVideoUri,
                    durationMs = ui.durationMs,
                    analyzedFps = ui.analyzedFps,
                    report = report,
                    frames = ui.frames.dropWhile { it.timestampMs < ui.startFromMs },
                    correctedRepCount = ui.correctedRepCount,
                    userNote = ui.userNote
                ).id
            }
            container.videoReportRepository.deleteOriginalVideoOnly(id)
            container.haptics.soft()
            _state.update {
                it.copy(
                    savedReportId = id,
                    localVideoUri = null,
                    videoDeleted = true,
                    message = "已保留分析报告与骨架轨迹，并移除原始录像引用"
                )
            }
        }
    }

    fun deleteSavedReport(reportId: String) {
        viewModelScope.launch {
            container.videoReportRepository.deleteReport(reportId)
            container.haptics.soft()
            _state.update { ui ->
                if (ui.savedReportId == reportId) {
                    ui.copy(
                        localVideoUri = null,
                        report = null,
                        frames = emptyList(),
                        subjectSelection = null,
                        lockedTrackId = null,
                        savedReportId = null,
                        correctedRepCount = null,
                        userNote = "",
                        message = "已删除该条视觉分析报告"
                    )
                } else {
                    ui.copy(message = "已删除该条视觉分析报告")
                }
            }
        }
    }

    fun loadSavedReport(entity: SetVideoReportEntity) {
        analyzeJob?.cancel()
        cachedVideoUri = null
        cachedMultiFrames = emptyList()
        val repo = container.videoReportRepository
        val frames = repo.parseTimeline(entity.timelineJson)
        val report = repo.restore(entity, frames)
        val nextToken = ++tokenSeq
        _state.update {
            it.copy(
                pattern = report.pattern,
                reportName = entity.exerciseName,
                startFromMs = 0L,
                exported = false,
                exporting = false,
                customTitle = if (entity.exerciseId == VideoReportRepository.FREE_VISION_EXERCISE_ID) entity.exerciseName else "",
                localVideoUri = entity.localVideoUri,
                analysisToken = nextToken,
                videoDeleted = entity.videoDeleted,
                durationMs = entity.durationMs,
                analyzedFps = entity.analyzedFps,
                analysisElapsedMs = null,
                analyzing = false,
                report = report,
                frames = frames,
                subjectSelection = null,
                lockedTrackId = null,
                correctedRepCount = entity.correctedRepCount ?: entity.autoRepCount,
                userNote = entity.userNote ?: "",
                savedReportId = entity.id,
                message = null,
                error = null
            )
        }
    }
}
