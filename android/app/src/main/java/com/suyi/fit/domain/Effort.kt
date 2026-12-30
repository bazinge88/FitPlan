package com.suyi.fit.domain

/**
 * 主观用力程度（RPE）三档：只在用户主动选择时记录，不强迫每次打卡都填。
 * 推荐引擎会用它做自动调节：打满但仍轻松可提前进阶，接近力竭则先稳住。
 */
enum class EffortLevel(val rpe: Int, val label: String) {
    EASY(6, "轻松"),
    MODERATE(8, "适中"),
    HARD(10, "力竭");

    companion object {
        fun fromRpe(rpe: Int?): EffortLevel? = entries.firstOrNull { it.rpe == rpe }
    }
}

/** 用于历史/战报展示的 RPE 文本。 */
fun rpeLabel(rpe: Int?): String = when {
    rpe == null -> ""
    rpe <= 7 -> "轻松"
    rpe <= 8 -> "适中"
    else -> "力竭"
}
