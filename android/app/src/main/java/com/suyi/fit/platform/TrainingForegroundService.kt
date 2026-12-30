package com.suyi.fit.platform

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.suyi.fit.FitApp

/**
 * 训练进行中前台服务：
 * 锁屏或切后台时保活进程与倒计时状态同步，避免 ColorOS 冻结应用导致锁屏通知消失或倒计时卡死。
 */
class TrainingForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val app = applicationContext as? FitApp
        val notification = app?.notifications?.currentNotificationForService()
        if (notification == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        runCatching {
            ServiceCompat.startForeground(this, TrainingNotifications.NOTIFICATION_ID, notification, type)
        }.onFailure {
            stopSelf()
        }
        return START_STICKY
    }

    companion object {
        private const val ACTION_START = "com.suyi.fit.action.START_TRAINING_SERVICE"
        private const val ACTION_STOP = "com.suyi.fit.action.STOP_TRAINING_SERVICE"

        fun sync(context: Context, active: Boolean, fallbackNotify: () -> Unit) {
            if (active) {
                val intent = Intent(context, TrainingForegroundService::class.java).setAction(ACTION_START)
                val started = runCatching {
                    ContextCompat.startForegroundService(context, intent)
                }.isSuccess
                if (!started) {
                    fallbackNotify()
                }
            } else {
                // 仅在停止时尝试 stopService，避免后台限制触发 ForegroundServiceStartNotAllowedException
                runCatching {
                    context.stopService(Intent(context, TrainingForegroundService::class.java))
                }
            }
        }
    }
}
