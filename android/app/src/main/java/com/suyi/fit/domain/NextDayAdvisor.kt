package com.suyi.fit.domain

data class DaySuggestion(
    val dayId: String,
    val dayTitle: String,
    val lastTrainedAt: Long?,
    val daysSince: Int?,
    val reason: String
)

/** 今日建议：优先选最久没练、或从未练过且有动作的训练日。 */
object NextDayAdvisor {
    private const val DAY_MS = 86_400_000L

    fun suggest(
        days: List<PlanDay>,
        lastTrainedByDay: Map<String, Long>,
        nowWallMs: Long
    ): DaySuggestion? {
        val active = days.filter { day -> day.blocks.any { it.slots.isNotEmpty() } }
        if (active.isEmpty()) return null
        val target = active.minWithOrNull(
            compareBy<PlanDay> { lastTrainedByDay[it.id] ?: Long.MIN_VALUE }.thenBy { it.sortOrder }
        ) ?: return null
        val last = lastTrainedByDay[target.id]
        val daysSince = last?.let { ((nowWallMs - it).coerceAtLeast(0L) / DAY_MS).toInt() }
        val reason = when {
            last == null -> "还没练过 · 从这一天开始"
            daysSince != null && daysSince <= 0 -> "今天已经练过 · 可换一天轻松补量"
            else -> "已隔 " + daysSince + " 天没练"
        }
        return DaySuggestion(target.id, target.title, last, daysSince, reason)
    }
}
