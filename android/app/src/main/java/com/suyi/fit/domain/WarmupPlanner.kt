package com.suyi.fit.domain

import kotlin.math.abs

data class WarmupSet(val weightKg: Double, val reps: Int, val percent: Int)

/** 热身组建议：按工作组重量给出 40% / 60% / 80% 三档，0.5kg 吸附并去重。 */
object WarmupPlanner {
    private val STEPS = listOf(40 to 10, 60 to 6, 80 to 3)

    fun plan(workingWeightKg: Double): List<WarmupSet> {
        if (workingWeightKg <= 0.0) return emptyList()
        val result = mutableListOf<WarmupSet>()
        for ((percent, reps) in STEPS) {
            val snapped = Invariants.snapHalfKg(workingWeightKg * percent / 100.0)
            if (snapped <= 0.0 || snapped >= workingWeightKg - 0.01) continue
            if (result.none { abs(it.weightKg - snapped) < 0.01 }) {
                result += WarmupSet(snapped, reps, percent)
            }
        }
        return result
    }
}
