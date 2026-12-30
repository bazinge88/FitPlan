package com.suyi.fit.domain

import kotlin.math.abs

data class PlateSolution(
    val totalWeightKg: Double,
    val barWeightKg: Double,
    val perSidePlates: List<Double>,
    val achievedWeightKg: Double,
    val remainderKg: Double,
    val feasible: Boolean
) {
    val isEmptyBar: Boolean
        get() = perSidePlates.isEmpty() && abs(totalWeightKg - barWeightKg) < 0.01
}

/**
 * 杠铃片装片计算（纯函数）：给目标总重 → 每侧应挂的片。
 * 贪心从大到小装片，对常见片组可精确凑出；凑不满时返回最近可装重量与差额。
 */
object PlateMath {
    val DEFAULT_PLATES: List<Double> = listOf(25.0, 20.0, 15.0, 10.0, 5.0, 2.5, 1.25)
    private const val EPS = 0.01

    fun solve(
        totalWeightKg: Double,
        barWeightKg: Double = 20.0,
        availablePlatesKg: List<Double> = DEFAULT_PLATES
    ): PlateSolution {
        val safeBar = barWeightKg.coerceIn(0.0, 50.0)
        val safeTotal = Invariants.snapHalfKg(totalWeightKg.coerceAtLeast(0.0))
        if (safeTotal < safeBar) {
            return PlateSolution(safeTotal, safeBar, emptyList(), safeBar, safeTotal - safeBar, false)
        }
        var remainingPerSide = ((safeTotal - safeBar) / 2.0).coerceAtLeast(0.0)
        val plates = availablePlatesKg
            .filter { it >= 0.25 && it.isFinite() }
            .distinct()
            .sortedDescending()
        val chosen = mutableListOf<Double>()
        for (plate in plates) {
            var guard = 0
            while (remainingPerSide + EPS >= plate && guard++ < 64) {
                chosen += plate
                remainingPerSide -= plate
            }
        }
        val achieved = Invariants.snapHalfKg(safeBar + chosen.sum() * 2.0)
        val remainder = Invariants.snapHalfKg(safeTotal - achieved)
        return PlateSolution(
            totalWeightKg = safeTotal,
            barWeightKg = safeBar,
            perSidePlates = chosen,
            achievedWeightKg = achieved,
            remainderKg = remainder,
            feasible = abs(remainder) <= 0.25
        )
    }

    fun describe(solution: PlateSolution): String = when {
        !solution.feasible -> "低于空杆 " + Invariants.formatWeight(solution.barWeightKg) + "kg"
        solution.perSidePlates.isEmpty() -> "空杆"
        else -> solution.perSidePlates.joinToString(" + ") { Invariants.formatWeight(it) } + " /侧"
    }
}
