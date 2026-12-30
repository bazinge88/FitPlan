package com.suyi.fit.platform

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

data class NotificationDiagnosticStatus(
    val appNotificationsEnabled: Boolean,
    val channelExists: Boolean,
    val channelImportance: Int,
    val channelLockscreenVisibility: Int,
    val legacyChannelBlocked: Boolean,
    val canPostPromoted: Boolean?,
    val activePromoted: Boolean?,
    val ignoringBatteryOptimizations: Boolean,
    val systemLockscreenEnabled: Boolean?,
    val systemHidePrivate: Boolean?
) {
    val isHealthy: Boolean
        get() = appNotificationsEnabled &&
            !legacyChannelBlocked &&
            (!channelExists || channelImportance >= NotificationManager.IMPORTANCE_DEFAULT) &&
            (channelLockscreenVisibility != Notification.VISIBILITY_SECRET) &&
            (systemLockscreenEnabled != false)

    fun summaryLines(): List<String> = buildList {
        add(if (appNotificationsEnabled) "应用通知权限：已开启" else "应用通知权限：未开启（请先授权）")
        when {
            legacyChannelBlocked -> add("通知渠道：检测到旧渠道被手动关闭，请在系统设置中重新开启")
            !channelExists -> add("实时训练渠道：尚未激活（开始训练并开启开关后自动建立）")
            channelImportance == NotificationManager.IMPORTANCE_NONE -> add("实时训练渠道：已被系统关闭")
            channelImportance < NotificationManager.IMPORTANCE_DEFAULT ->
                add("实时训练渠道：当前为低重要性（ColorOS 会从锁屏隐藏，建议调为「重要/默认」）")
            else -> add("实时训练渠道：高重要性静音（锁屏可见且不打断音乐）")
        }
        if (channelExists && channelLockscreenVisibility == Notification.VISIBILITY_SECRET) {
            add("渠道锁屏可见性：已设为「不显示」，请在渠道设置中改为「显示」")
        }
        if (canPostPromoted != null) {
            val promotedText = when {
                activePromoted == true -> "Live Updates 实时活动：已激活"
                canPostPromoted -> "Live Updates 实时活动：系统允许"
                else -> "Live Updates 实时活动：当前被系统限制（仍保留高优锁屏通知）"
            }
            add(promotedText)
        }
        add(
            if (ignoringBatteryOptimizations) "后台电池策略：不受限"
            else "后台电池策略：受系统优化（锁屏长休息建议设为「允许后台运行」）"
        )
        if (systemLockscreenEnabled == false) {
            add("系统锁屏通知：当前系统全局关闭了锁屏通知")
        } else if (systemHidePrivate == true) {
            add("系统锁屏隐私：当前全局隐藏敏感内容（Fit 已声明 PUBLIC，若仍折叠请检查系统锁屏设置）")
        }
    }
}

object NotificationDiagnostics {

    fun inspect(context: Context): NotificationDiagnosticStatus {
        val manager = context.getSystemService(NotificationManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        val appEnabled = manager?.areNotificationsEnabled() == true

        val channel = manager?.getNotificationChannel(TrainingNotifications.CHANNEL_ID)
        val legacyChannel = manager?.getNotificationChannel(TrainingNotifications.LEGACY_CHANNEL_ID)
        val legacyBlocked = legacyChannel?.importance == NotificationManager.IMPORTANCE_NONE

        val canPromoted = if (Build.VERSION.SDK_INT >= 36 && manager != null) {
            runCatching { manager.canPostPromotedNotifications() }.getOrNull()
        } else {
            null
        }

        val activePromoted = if (Build.VERSION.SDK_INT >= 36 && manager != null) {
            runCatching {
                val active = manager.activeNotifications.firstOrNull { it.id == TrainingNotifications.NOTIFICATION_ID }
                active?.let { (it.notification.flags and Notification.FLAG_PROMOTED_ONGOING) != 0 }
            }.getOrNull()
        } else {
            null
        }

        val batteryUnrestricted = runCatching {
            power?.isIgnoringBatteryOptimizations(context.packageName) == true
        }.getOrDefault(false)

        val lockShow = readSecureInt(context, "lock_screen_show_notifications")?.let { it != 0 }
        val allowPrivate = readSecureInt(context, "lock_screen_allow_private_notifications")?.let { it == 0 }

        return NotificationDiagnosticStatus(
            appNotificationsEnabled = appEnabled,
            channelExists = channel != null,
            channelImportance = channel?.importance ?: NotificationManager.IMPORTANCE_NONE,
            channelLockscreenVisibility = channel?.lockscreenVisibility ?: Notification.VISIBILITY_PUBLIC,
            legacyChannelBlocked = legacyBlocked,
            canPostPromoted = canPromoted,
            activePromoted = activePromoted,
            ignoringBatteryOptimizations = batteryUnrestricted,
            systemLockscreenEnabled = lockShow,
            systemHidePrivate = allowPrivate
        )
    }

    private fun readSecureInt(context: Context, key: String): Int? = runCatching {
        Settings.Secure.getInt(context.contentResolver, key)
    }.getOrNull()

    fun channelSettingsIntent(context: Context): Intent {
        val manager = context.getSystemService(NotificationManager::class.java)
        val hasChannel = manager?.getNotificationChannel(TrainingNotifications.CHANNEL_ID) != null
        return if (hasChannel && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, TrainingNotifications.CHANNEL_ID)
        } else {
            appNotificationSettingsIntent(context)
        }
    }

    fun appNotificationSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    fun appDetailsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
}
