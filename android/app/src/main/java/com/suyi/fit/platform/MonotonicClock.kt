package com.suyi.fit.platform

import android.os.SystemClock

/**
 * 单调时钟：所有倒计时只认 elapsedRealtime，绝不依赖墙钟或 delay 累加。
 * 墙钟仅作为"设备重启后 elapsedRealtime 归零"的兜底。
 */
interface MonotonicClock {
    fun elapsedRealtimeMs(): Long
    fun wallClockMs(): Long
}

class AndroidMonotonicClock : MonotonicClock {
    override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()
    override fun wallClockMs(): Long = System.currentTimeMillis()
}

/** 测试用可控时钟：直接推进时间戳，验证漂移免疫。 */
class FakeMonotonicClock(
    private var elapsed: Long = 1_000L,
    private var wall: Long = 1_700_000_000_000L
) : MonotonicClock {
    override fun elapsedRealtimeMs(): Long = elapsed
    override fun wallClockMs(): Long = wall

    /** 模拟息屏/后台：elapsed 与 wall 同步前进。 */
    fun advance(millis: Long) {
        elapsed += millis
        wall += millis
    }

    /** 模拟进程被杀 + 设备重启：elapsedRealtime 归零，墙钟继续。 */
    fun reboot() {
        elapsed = 0L
    }
}
