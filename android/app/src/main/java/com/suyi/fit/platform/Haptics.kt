package com.suyi.fit.platform

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * 非侵入式触觉：只走 VibrationEffect，绝不请求 AudioFocus，
 * 因此不会打断用户正在播放的蓝牙音乐。
 *
 * 波形沿用 v1 调教：刻度 8ms 轻震、打卡 [12,20,18]、软反馈 6ms。
 */
class Haptics(context: Context) {

    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }.getOrNull()

    private val available: Boolean = vibrator?.hasVibrator() == true

    /** 由设置页控制：关闭后所有振动静默。 */
    @Volatile
    var enabled: Boolean = true

    /** 刻度轻震：探针吸附 / 重量步进。 */
    fun tick() = vibrate(VibrationEffect.createOneShot(8L, 60))

    /** 软反馈：次要按钮。 */
    fun soft() = vibrate(VibrationEffect.createOneShot(6L, 40))

    /** 打卡确认：v1 的 [12, 20, 18] 波形。 */
    fun confirm() = vibrate(
        VibrationEffect.createWaveform(longArrayOf(0L, 12L, 20L, 18L), intArrayOf(0, 120, 0, 90), -1)
    )

    /** 计时结束：短促双震。 */
    fun restFinished() = vibrate(
        VibrationEffect.createWaveform(longArrayOf(0L, 40L, 60L, 40L), intArrayOf(0, 150, 0, 150), -1)
    )

    private fun vibrate(effect: VibrationEffect) {
        if (!available || !enabled) return
        runCatching { vibrator?.vibrate(effect) }
    }
}
