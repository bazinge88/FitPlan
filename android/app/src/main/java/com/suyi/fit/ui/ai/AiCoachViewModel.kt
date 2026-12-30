package com.suyi.fit.ui.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.suyi.fit.data.ai.AiConfig
import com.suyi.fit.data.entity.AiPlanRevisionEntity
import com.suyi.fit.di.AppContainer
import com.suyi.fit.domain.ai.AiContextSummary
import com.suyi.fit.domain.ai.AiPlanDiff
import com.suyi.fit.domain.ai.AiPlanProposal
import com.suyi.fit.domain.ai.AiProposalValidator
import com.suyi.fit.domain.ai.AiValidationResult
import com.suyi.fit.domain.ai.ReadinessInput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PendingAiSuggestion(
    val prompt: String,
    val proposal: AiPlanProposal,
    val diffs: List<AiPlanDiff>,
    val days: List<com.suyi.fit.domain.PlanDay>
)

data class AiCoachUiState(
    val config: AiConfig = AiConfig(),
    val readiness: ReadinessInput = ReadinessInput(),
    val readinessConfirmed: Boolean = false,
    val prompt: String = "",
    val preview: AiContextSummary? = null,
    val loading: Boolean = false,
    val testingConnection: Boolean = false,
    val availableModels: List<String> = emptyList(),
    val testStatus: String? = null,
    val error: String? = null,
    val message: String? = null,
    val suggestion: PendingAiSuggestion? = null,
    val latestRevision: AiPlanRevisionEntity? = null
)

class AiCoachViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(AiCoachUiState(config = container.aiConfigRepository.config.value))
    val state: StateFlow<AiCoachUiState> = _state.asStateFlow()

    private var previewJob: Job? = null
    private var recommendedDayId: String? = null
    private var inputDate = java.time.LocalDate.now()

    init {
        viewModelScope.launch {
            container.aiConfigRepository.config.collect { cfg ->
                _state.update { it.copy(config = cfg) }
            }
        }
        viewModelScope.launch {
            container.aiPlanApplier.observeLatestRevision()
                .catch { _state.update { it.copy(error = "暂时无法读取计划修订记录") } }
                .collect { rev -> _state.update { it.copy(latestRevision = rev) } }
        }
    }

    fun open(dayId: String?) {
        recommendedDayId = dayId
        if (_state.value.loading) return
        val today = java.time.LocalDate.now()
        if (today != inputDate) {
            inputDate = today
            _state.update { it.copy(readiness = ReadinessInput(), readinessConfirmed = false,
                prompt = "", suggestion = null, message = null, error = null) }
        }
        refreshPreview()
    }

    fun updateReadiness(next: ReadinessInput) {
        if (_state.value.loading) return
        _state.update { it.copy(readiness = next, readinessConfirmed = true, suggestion = null, message = null) }
        refreshPreview(debounce = true)
    }

    fun updatePrompt(value: String) {
        if (_state.value.loading) return
        _state.update { it.copy(prompt = value.take(2000), suggestion = null, message = null) }
    }

    private suspend fun buildPreview(ui: AiCoachUiState): AiContextSummary {
        container.seedJob.await()
        val now = container.clock.wallClockMs()
        return container.aiContextBuilder.build(
            readiness = ui.readiness,
            trainingPreference = ui.config.trainingPreference,
            nowMs = now,
            videoInsightsNote = container.videoReportRepository.buildAiVideoSummary(now),
            readinessConfirmed = ui.readinessConfirmed,
            recommendedDayId = recommendedDayId
        )
    }

    fun refreshPreview(debounce: Boolean = false) {
        previewJob?.cancel()
        _state.update { it.copy(preview = null, error = null) }
        previewJob = viewModelScope.launch {
            try {
                if (debounce) delay(250)
                val summary = buildPreview(_state.value)
                _state.update { it.copy(preview = summary) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _state.update { it.copy(error = "训练摘要读取失败，未发送任何数据") }
            }
        }
    }

    fun saveConfig(
        enabled: Boolean,
        baseUrl: String,
        modelName: String,
        trainingPreference: String,
        newApiKey: String?
    ): Boolean {
        if (_state.value.loading || _state.value.testingConnection) return false
        if (enabled && (baseUrl.isBlank() || modelName.isBlank() ||
                (!_state.value.config.hasApiKey && newApiKey.isNullOrBlank()))) {
            _state.update { it.copy(error = "请填写 API 地址、模型名称与 API Key", testStatus = null) }
            return false
        }
        try {
            container.aiConfigRepository.updateSettings(enabled, baseUrl, modelName, trainingPreference, newApiKey)
        } catch (err: Exception) {
            _state.update { it.copy(error = err.message ?: "AI 设置保存失败", testStatus = null) }
            return false
        }
        _state.update { it.copy(testStatus = "AI 设置已保存", suggestion = null, error = null, preview = null, message = null) }
        return true
    }

    fun clearApiKey() {
        if (_state.value.loading || _state.value.testingConnection) return
        container.aiConfigRepository.clearApiKey()
        _state.update { it.copy(testStatus = "已清除 API Key", suggestion = null, error = null) }
    }

    fun testConnection(baseUrl: String, typedApiKey: String, modelName: String) {
        if (_state.value.testingConnection || _state.value.loading) return
        val key = keyForEndpoint(baseUrl, typedApiKey) ?: return
        viewModelScope.launch {
            _state.update { it.copy(testingConnection = true, testStatus = null, error = null) }
            val result = container.aiClient.testConnection(baseUrl, key, modelName)
            _state.update {
                it.copy(
                    testingConnection = false,
                    testStatus = result.getOrNull(),
                    error = result.exceptionOrNull()?.message
                )
            }
        }
    }

    fun fetchModels(baseUrl: String, typedApiKey: String) {
        if (_state.value.testingConnection || _state.value.loading) return
        val key = keyForEndpoint(baseUrl, typedApiKey) ?: return
        viewModelScope.launch {
            _state.update { it.copy(testingConnection = true, error = null, testStatus = null) }
            val result = container.aiClient.listModels(baseUrl, key)
            result.onSuccess { models ->
                _state.update {
                    it.copy(
                        testingConnection = false,
                        availableModels = models,
                        testStatus = "已获取 ${models.size} 个模型"
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(testingConnection = false, error = err.message) }
            }
        }
    }

    private fun keyForEndpoint(baseUrl: String, typedKey: String): String? {
        if (typedKey.isNotBlank()) return typedKey.trim()
        if (_state.value.config.hasApiKey && baseUrl.trim().trimEnd('/') != _state.value.config.normalizedBaseUrl()) {
            _state.update { it.copy(error = "更换接口地址时请重新输入对应的 API Key", testStatus = null) }
            return null
        }
        return container.aiConfigRepository.readApiKey().orEmpty()
    }

    private fun coachAction(action: suspend () -> Unit) {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true, error = null, message = null) }
        viewModelScope.launch {
            try {
                action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _state.update { it.copy(error = "AI 处理失败，请重试。离线训练不受影响。") }
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    fun submitQuery() {
        val ui = _state.value
        val cfg = ui.config
        val query = ui.prompt.trim()
        val summary = ui.preview ?: return
        if (ui.loading || !cfg.enabled || query.isBlank()) return
        coachAction {
            _state.update { it.copy(suggestion = null) }
            val key = withContext(Dispatchers.IO) { container.aiConfigRepository.readApiKey() }
            if (key.isNullOrBlank()) {
                _state.update { it.copy(error = "无法读取 API Key，请在设置中重新保存") }
                return@coachAction
            }
            // 即使在预览后从通知完成训练，也不静默上传变化后的内容。
            val latest = buildPreview(ui)
            if (latest != summary) {
                _state.update { it.copy(preview = latest, message = "训练数据已变化，请查看新摘要后重新发送") }
                return@coachAction
            }
            val result = container.aiClient.completeStructured(
                cfg.normalizedBaseUrl(), key, cfg.modelName,
                com.suyi.fit.data.ai.AiContextBuilder.SYSTEM_PROMPT,
                summary.payloadText + "\n## 用户本次诉求\n" + query
            )
            val raw = result.getOrElse { err ->
                _state.update { it.copy(error = "请求失败：" + (err.message ?: "请检查网络与接口配置")) }
                return@coachAction
            }
            val validated = withContext(Dispatchers.Default) {
                AiProposalValidator.parseAndValidate(raw, summary.visibleDays)
            }
            when (validated) {
                is AiValidationResult.Invalid -> _state.update { it.copy(error = validated.reason) }
                is AiValidationResult.Valid -> {
                    _state.update { it.copy(suggestion = PendingAiSuggestion(
                        query, validated.proposal, validated.diffs, summary.visibleDays
                    )) }
                    container.haptics.confirm()
                }
            }
        }
    }

    fun applySuggestion() {
        val pending = _state.value.suggestion ?: return
        coachAction {
            container.aiPlanApplier.applyProposal(
                pending.prompt, pending.proposal, pending.diffs, expectedDays = pending.days
            ).onSuccess {
                container.haptics.confirm()
                _state.update { it.copy(suggestion = null, message = "已更新训练模板，可撤回修改") }
                refreshPreview()
            }.onFailure { err ->
                _state.update { it.copy(error = err.message ?: "应用修改失败") }
            }
        }
    }

    fun dismissSuggestion() {
        if (!_state.value.loading) _state.update { it.copy(suggestion = null) }
    }

    fun revertLastRevision() {
        val revision = _state.value.latestRevision ?: return
        coachAction {
            container.aiPlanApplier.revertLastRevision(revision.id).onSuccess { msg ->
                container.haptics.soft()
                _state.update { it.copy(message = msg, suggestion = null) }
                refreshPreview()
            }.onFailure { err ->
                _state.update { it.copy(error = err.message ?: "撤回失败") }
            }
        }
    }
}
