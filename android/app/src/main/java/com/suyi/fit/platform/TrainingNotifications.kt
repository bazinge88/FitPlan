package com.suyi.fit.platform

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.lifecycle.viewModelScope
import com.suyi.fit.FitApp
import com.suyi.fit.MainActivity
import com.suyi.fit.R
import com.suyi.fit.domain.Invariants
import com.suyi.fit.domain.MetricType
import com.suyi.fit.domain.RestKind
import com.suyi.fit.domain.SessionStatus
import com.suyi.fit.domain.fsm.ExecutionState
import com.suyi.fit.ui.workout.SessionUndoEntry
import com.suyi.fit.ui.workout.WorkoutViewModel
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal data class QuickInput(
    val session: String,
    val slot: String,
    val round: Int,
    val stage: Int,
    val weight: Double?,
    val reps: Int,
    val durationSec: Int? = null,
    val distanceMeters: Double? = null,
    val warmup: Boolean = false,
    val rpe: Int? = null
) {
    fun matches(state: ExecutionState) =
        session == state.sessionId &&
            slot == state.currentSlot?.id &&
            round == state.roundIndex &&
            stage == state.clusterStage
}

internal enum class Control(val label: String) {
    LOG("完成本组"),
    SHORTER("−15 秒"),
    LONGER("+15 秒"),
    SKIP("结束休息"),
    UNDO("撤销上组"),
    ADD_ROUND("再加一轮"),
    FINISH_BLOCK("进下一块")
}

internal fun controls(rest: Boolean, canLog: Boolean, undo: Boolean) = buildList {
    if (rest) {
        if (!undo) add(Control.SHORTER)
        add(Control.LONGER)
        add(Control.SKIP)
    } else if (canLog) {
        add(Control.LOG)
    }
    if (undo) add(Control.UNDO)
}

internal data class NotificationCard(
    val state: ExecutionState,
    val input: QuickInput?,
    val undoId: String?,
    val undoSummary: String?
) {
    // 休息中只有调时、结束休息和撤销。异步刷新下组推荐重量不应使这些操作失效。
    fun sameActions(other: NotificationCard?): Boolean =
        other != null && state == other.state && undoId == other.undoId &&
            (state.rest != null || input == other.input)
}

class TrainingNotifications(private val app: FitApp, private val vm: WorkoutViewModel) {

    companion object {
        const val CHANNEL_ID = "training_live_v2"
        const val LEGACY_CHANNEL_ID = "training"
        const val NOTIFICATION_ID = 320
        private const val REST_ALARM_ACTION = "com.suyi.fit.action.REST_ALARM_CHECK"
    }

    private val manager = app.getSystemService(NotificationManager::class.java)
    private val alarmManager = app.getSystemService(AlarmManager::class.java)
    private val input = MutableStateFlow<QuickInput?>(null)
    private var current: NotificationCard? = null
    private var currentNotification: Notification? = null
    private var token = ""
    private var lastRestAlarmKey: Long? = null

    fun currentNotificationForService(): Notification? = currentNotification

    fun updateInput(state: ExecutionState, weight: Double?, reps: Int, warmup: Boolean, rpe: Int?) {
        val slot = state.currentSlot ?: return
        input.value = QuickInput(
            session = state.sessionId,
            slot = slot.id,
            round = state.roundIndex,
            stage = state.clusterStage,
            weight = weight,
            reps = reps,
            warmup = warmup,
            rpe = rpe
        )
    }

    private fun card(): NotificationCard? {
        val ui = vm.state.value
        val state = ui.execution ?: return null
        val slot = state.currentSlot ?: return null
        if (!ui.settings.trainingNotification || state.status != SessionStatus.ACTIVE) return null

        val cached = input.value?.takeIf { it.matches(state) }
        val carryWeight = ui.weightRecommendation?.takeIf { it.slotId == slot.id }?.weightKg
            ?: ui.lastLogged?.takeIf { it.exerciseId == slot.exerciseId }?.weightKg
            ?: slot.latestWeightKg
            ?: slot.targetWeightKg

        val entry: QuickInput? = when {
            state.pendingOptionalRound -> null
            slot.metric == MetricType.WEIGHT_REPS -> cached ?: QuickInput(
                session = state.sessionId,
                slot = slot.id,
                round = state.roundIndex,
                stage = state.clusterStage,
                weight = carryWeight,
                reps = if (slot.isCluster) {
                    slot.clusterSplits.getOrNull(state.clusterStage) ?: slot.repsMin ?: 8
                } else {
                    slot.repsMin ?: 8
                }
            )
            slot.metric == MetricType.ISOMETRIC_SEC && slot.durationMin != null -> QuickInput(
                session = state.sessionId,
                slot = slot.id,
                round = state.roundIndex,
                stage = state.clusterStage,
                weight = carryWeight,
                reps = 0,
                durationSec = slot.durationMin
            )
            slot.metric == MetricType.DISTANCE_M && slot.distanceMeters != null -> QuickInput(
                session = state.sessionId,
                slot = slot.id,
                round = state.roundIndex,
                stage = state.clusterStage,
                weight = carryWeight,
                reps = 0,
                distanceMeters = slot.distanceMeters
            )
            else -> null
        }
        val undoKey = ui.undoReceipt?.setId ?: ui.undoEntry?.let { "snap:${it.summary}" }
        return NotificationCard(state, entry, undoKey, ui.undoEntry?.summary)
    }

    fun start() {
        vm.viewModelScope.launch {
            combine(vm.state, input) { _, _ -> card() }.distinctUntilChanged().collect { show(it) }
        }
        vm.viewModelScope.launch {
            vm.state.map { ui ->
                ui.execution?.takeIf {
                    ui.settings.trainingNotification && it.status == SessionStatus.ACTIVE
                }?.rest
            }.distinctUntilChanged().collectLatest { rest ->
                if (rest != null) {
                    scheduleRestAlarm(rest.targetElapsedMs)
                    val left = rest.remainingMs(vm.clock.elapsedRealtimeMs(), vm.clock.wallClockMs())
                    if (left > 0L) delay(left)
                    if (vm.state.value.execution?.rest == rest) {
                        vm.onRestElapsed()
                    }
                } else {
                    cancelRestAlarm()
                }
            }
        }
    }

    private fun NotificationCard.buttons(): List<Control> {
        if (state.rest == null && state.pendingOptionalRound) {
            return buildList {
                add(Control.ADD_ROUND)
                add(Control.FINISH_BLOCK)
                if (undoId != null) add(Control.UNDO)
            }
        }
        return controls(
            rest = state.rest != null,
            canLog = input != null && !input.warmup,
            undo = undoId != null
        )
    }

    private fun buttonLabel(card: NotificationCard, button: Control): String {
        if (button == Control.LOG) {
            val slot = card.state.currentSlot
            if (slot != null && slot.isCluster) {
                return "完成第 ${card.state.clusterStage + 1} 段"
            }
        }
        if (button == Control.UNDO && card.undoId?.startsWith("snap:") == true) {
            return "撤销操作"
        }
        return button.label
    }

    internal fun dispatch(uri: Uri): Job? {
        val snapshot = current ?: return null
        if (uri.host != token || !snapshot.sameActions(card())) return null
        val action = snapshot.buttons().firstOrNull { it.name == uri.lastPathSegment } ?: return null
        return when (action) {
            Control.LOG -> snapshot.input?.let {
                vm.completeSet(it.weight, it.reps.takeIf { _ -> snapshot.state.currentSlot?.metric == MetricType.WEIGHT_REPS }, it.durationSec, it.distanceMeters, false, it.rpe)
            }
            Control.SHORTER -> vm.adjustRest(-15)
            Control.LONGER -> vm.adjustRest(15)
            Control.SKIP -> vm.skipRest()
            Control.UNDO -> vm.undoLastSet()
            Control.ADD_ROUND -> vm.addExtraRound()
            Control.FINISH_BLOCK -> vm.finishBlockNow()
        }
    }

    internal fun onRestAlarmFired(): Job? {
        val rest = vm.state.value.execution?.rest ?: return null
        val remaining = rest.remainingMs(vm.clock.elapsedRealtimeMs(), vm.clock.wallClockMs())
        if (remaining <= 500L) {
            return vm.onRestElapsed()
        }
        return null
    }

    private fun ensureChannel() {
        val legacy = manager.getNotificationChannel(LEGACY_CHANNEL_ID)
        if (legacy != null && legacy.importance != NotificationManager.IMPORTANCE_NONE) {
            runCatching { manager.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
        }
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val channel = NotificationChannel(CHANNEL_ID, "训练实时助手", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "锁屏显示当前训练动作、休息倒计时与快捷打卡（静音不打断音乐）"
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun show(card: NotificationCard?) {
        if (card == null || !card.sameActions(current)) token = UUID.randomUUID().toString()
        current = card
        if (card == null || !manager.areNotificationsEnabled()) {
            currentNotification = null
            cancelRestAlarm()
            TrainingForegroundService.sync(app, active = false, fallbackNotify = {})
            manager.cancel(NOTIFICATION_ID)
            FitWorkoutWidgetProvider.updateAll(app, null)
            return
        }
        ensureChannel()
        val notification = buildNotification(card)
        currentNotification = notification
        manager.notify(NOTIFICATION_ID, notification)
        TrainingForegroundService.sync(app, active = true) {
            manager.notify(NOTIFICATION_ID, notification)
        }
        FitWorkoutWidgetProvider.updateAll(app, buildWidgetSnapshot(card))
    }

    private fun buildNotification(card: NotificationCard): Notification {
        val state = card.state
        val slot = state.currentSlot!!
        val block = state.currentBlock
        val rest = state.rest
        val open = PendingIntent.getActivity(
            app,
            0,
            Intent(app, MainActivity::class.java).setAction(MainActivity.OPEN_TRAINING),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val roundText = "第 ${state.roundIndex + 1}/${block?.roundsMax ?: 1} 组"
        val clusterText = if (slot.isCluster) " · 第 ${state.clusterStage + 1}/${slot.clusterSplits.size} 段" else ""
        val setSummary = formatSetInputSummary(card, slot)
        val progressText = "${state.totalSetsLogged}/${state.setsPlanned} 组"

        val title = when {
            rest != null && rest.kind == RestKind.INTRA_SET -> "微间歇 · ${slot.name}$clusterText"
            rest != null -> "休息中 · 下组 ${slot.name}"
            else -> "${slot.name} · $roundText$clusterText"
        }
        val contentText = when {
            state.pendingOptionalRound && rest == null -> "基础轮次已完成 · 选择再加一轮或进下一块"
            rest != null -> "$roundText$clusterText · $setSummary"
            else -> "$setSummary · 总进度 $progressText"
        }
        val bigText = buildString {
            append(contentText)
            if (rest != null) {
                append("\n总进度 $progressText")
                if (state.pendingOptionalRound) {
                    append(" · 基础轮次已完成")
                }
            } else if (slot.targetLabel.isNotBlank()) {
                append("\n目标：").append(slot.targetLabel)
            }
            card.undoSummary?.let {
                append("\n刚记录：").append(it)
            }
        }

        val builder = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.fit_mark)
            .setColor(0xffff5a1f.toInt())
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .setContentTitle(title)
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setShowWhen(rest != null)
            .setRequestPromotedOngoing(true)

        if (Build.VERSION.SDK_INT >= 36) {
            runCatching {
                val chipText = if (rest != null) "休息" else "${state.roundIndex + 1}/${block?.roundsMax ?: 1}"
                builder.setShortCriticalText(chipText)
            }
        }

        if (rest != null) {
            val left = rest.remainingMs(vm.clock.elapsedRealtimeMs(), vm.clock.wallClockMs())
            builder.setWhen(vm.clock.wallClockMs() + left)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        }

        for (button in card.buttons()) {
            val intent = Intent(app, TrainingReceiver::class.java)
                .setData(Uri.parse("fit://$token/${button.name}"))
            val pending = PendingIntent.getBroadcast(
                app,
                button.ordinal + 1,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(NotificationCompat.Action.Builder(null, buttonLabel(card, button), pending).build())
        }
        return builder.build()
    }

    private fun formatSetInputSummary(card: NotificationCard, slot: com.suyi.fit.domain.PlanSlot): String {
        val entry = card.input
        return when {
            card.state.pendingOptionalRound -> "待确认加轮或进下一块"
            entry == null -> slot.targetLabel + " · 打开 Fit 记录"
            entry.warmup -> "热身组 · 打开 Fit 记录"
            slot.metric == MetricType.WEIGHT_REPS -> {
                val w = entry.weight?.let { "${Invariants.formatWeight(it)} kg" } ?: "自重"
                val rpe = entry.rpe?.let { " · RPE $it" } ?: ""
                "$w × ${entry.reps} 次$rpe"
            }
            slot.metric == MetricType.ISOMETRIC_SEC -> {
                val w = entry.weight?.let { "${Invariants.formatWeight(it)} kg · " } ?: ""
                "$w${entry.durationSec ?: slot.durationMin ?: 30} 秒"
            }
            slot.metric == MetricType.DISTANCE_M -> {
                val w = entry.weight?.let { "${Invariants.formatWeight(it)} kg · " } ?: ""
                val d = (entry.distanceMeters ?: slot.distanceMeters)?.let { Invariants.formatWeight(it) } ?: "0"
                "$w${d} 米"
            }
            else -> slot.targetLabel
        }
    }

    internal fun widgetSnapshot(): FitWorkoutWidgetProvider.Companion.WidgetSnapshot? =
        current?.let { buildWidgetSnapshot(it) }

    private fun buildWidgetSnapshot(card: NotificationCard): FitWorkoutWidgetProvider.Companion.WidgetSnapshot {
        val state = card.state
        val slot = state.currentSlot!!
        val block = state.currentBlock
        val rest = state.rest
        val roundText = "第 ${state.roundIndex + 1}/${block?.roundsMax ?: 1} 组"
        val setSummary = formatSetInputSummary(card, slot)
        val buttons = card.buttons()
        val primary = buttons.firstOrNull { it == Control.LOG || it == Control.SKIP || it == Control.ADD_ROUND }
        val secondary = buttons.firstOrNull { it == Control.UNDO || it == Control.LONGER || it == Control.FINISH_BLOCK }
            ?.takeIf { it != primary }

        val eyebrow = if (rest != null) {
            val sec = (rest.remainingMs(vm.clock.elapsedRealtimeMs(), vm.clock.wallClockMs()) / 1000L).coerceAtLeast(0L)
            "休息中 · 约 ${sec}s · $roundText"
        } else {
            "${state.dayTitle} · $roundText"
        }
        return FitWorkoutWidgetProvider.Companion.WidgetSnapshot(
            eyebrow = eyebrow,
            title = slot.name,
            detail = setSummary,
            primaryLabel = primary?.let { buttonLabel(card, it) } ?: "打开 Fit",
            primaryUri = primary?.let { Uri.parse("fit://$token/${it.name}") },
            secondaryLabel = secondary?.let { buttonLabel(card, it) },
            secondaryUri = secondary?.let { Uri.parse("fit://$token/${it.name}") }
        )
    }

    private fun scheduleRestAlarm(targetElapsedMs: Long) {
        if (lastRestAlarmKey == targetElapsedMs) return
        lastRestAlarmKey = targetElapsedMs
        val pi = restAlarmPendingIntent()
        runCatching {
            alarmManager?.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, targetElapsedMs, pi)
        }
    }

    private fun cancelRestAlarm() {
        if (lastRestAlarmKey == null) return
        lastRestAlarmKey = null
        runCatching { alarmManager?.cancel(restAlarmPendingIntent()) }
    }

    private fun restAlarmPendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        app,
        901,
        Intent(app, TrainingReceiver::class.java).setAction(REST_ALARM_ACTION),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

class TrainingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? FitApp ?: return
        val job: Job? = when {
            intent.action == "com.suyi.fit.action.REST_ALARM_CHECK" -> app.notifications.onRestAlarmFired()
            intent.data != null -> app.notifications.dispatch(intent.data!!)
            else -> null
        }
        if (job != null) {
            val pending = goAsync()
            job.invokeOnCompletion { pending.finish() }
        }
    }
}
