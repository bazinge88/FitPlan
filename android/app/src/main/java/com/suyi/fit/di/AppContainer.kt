package com.suyi.fit.di

import android.content.Context
import com.suyi.fit.data.FitDatabase
import com.suyi.fit.data.PlanRepository
import com.suyi.fit.data.SessionRepository
import com.suyi.fit.data.SettingsRepository
import com.suyi.fit.data.TelemetryRepository
import com.suyi.fit.data.ai.AiConfigRepository
import com.suyi.fit.data.ai.AiContextBuilder
import com.suyi.fit.data.ai.AiPlanApplier
import com.suyi.fit.data.ai.OpenAiCompatibleClient
import com.suyi.fit.data.backup.BackupService
import com.suyi.fit.data.seed.V2DatabaseSeeder
import com.suyi.fit.data.video.VideoReportRepository
import com.suyi.fit.platform.AndroidMonotonicClock
import com.suyi.fit.platform.Haptics
import com.suyi.fit.platform.MonotonicClock
import com.suyi.fit.platform.video.VideoPoseAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * 轻量手动依赖注入。没有 DI 框架、没有反射、没有全局单例地狱：
 * Application 持有一个实例，向 ViewModel 注入所需依赖。
 */
class AppContainer(context: Context) {

    val database: FitDatabase = FitDatabase.build(context)

    val clock: MonotonicClock = AndroidMonotonicClock()

    val haptics: Haptics = Haptics(context)

    val settingsRepository: SettingsRepository = SettingsRepository(context)

    val planRepository: PlanRepository = PlanRepository(database.workoutPlanDao())

    val telemetryRepository: TelemetryRepository = TelemetryRepository(database.telemetryAndHistoryDao())

    val sessionRepository: SessionRepository = SessionRepository(
        dao = database.sessionExecutionDao(),
        planRepository = planRepository,
        clock = clock
    )

    val backupService: BackupService = BackupService(context, database)

    val aiConfigRepository: AiConfigRepository = AiConfigRepository(context)

    val aiClient: OpenAiCompatibleClient = OpenAiCompatibleClient()

    val aiContextBuilder: AiContextBuilder = AiContextBuilder(database, planRepository)

    val aiPlanApplier: AiPlanApplier = AiPlanApplier(database)

    val videoAnalyzer: VideoPoseAnalyzer = VideoPoseAnalyzer(context)

    val videoReportRepository: VideoReportRepository = VideoReportRepository(context, database.videoReportDao())

    private val seeder = V2DatabaseSeeder(database)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 幂等预置 4 天计划：重复启动不会产生重复行，也不会覆盖用户修改。
     * 暴露 Job 供 ViewModel await —— 必须"先注入再恢复游标"，
     * 否则冷启动首帧可能因为计划表还没写完而丢掉挂起会话。
     */
    val seedJob: Deferred<Unit> = scope.async {
        runCatching { seeder.seedIfNeeded() }
        Unit
    }

    init {
        // 触觉开关跟随本地设置，关闭后所有振动静默。
        scope.launch {
            settingsRepository.settings.collect { haptics.enabled = it.hapticsEnabled }
        }
    }

    fun bootstrap(): Deferred<Unit> = seedJob
}
