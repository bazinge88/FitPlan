package com.suyi.fit.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * 数值边界：重量支持 -1000–1000 kg（负数表示助力/减重，0 表示纯自重，null 表示未填/不适用），
 * 次数 1–999，名称 40 字符。导入与 UI 输入共用同一套夹取逻辑。
 */
object Invariants {
    const val MIN_WEIGHT_KG = -1000.0
    const val MAX_WEIGHT_KG = 1000.0
    const val MIN_REPS = 1
    const val MAX_REPS = 999
    const val MAX_NAME_LENGTH = 40
    const val MAX_CUE_LENGTH = 240
    const val MAX_SETS_PER_SESSION = 2_000
    const val MAX_IMPORT_BYTES = 16 * 1024 * 1024
    const val MIN_DURATION_SEC = 1
    const val MAX_DURATION_SEC = 3_600
    const val MIN_DISTANCE_M = 0.5
    const val MAX_DISTANCE_M = 10_000.0
    const val MAX_ROUNDS = 99

    fun clampWeightKg(value: Double?): Double? {
        if (value == null || !value.isFinite()) return null
        return min(MAX_WEIGHT_KG, max(MIN_WEIGHT_KG, value))
    }

    fun clampReps(value: Int?): Int? {
        if (value == null) return null
        return min(MAX_REPS, max(MIN_REPS, value))
    }

    fun clampDurationSec(value: Int?): Int? {
        if (value == null) return null
        return min(MAX_DURATION_SEC, max(MIN_DURATION_SEC, value))
    }

    fun clampDistanceMeters(value: Double?): Double? {
        if (value == null || !value.isFinite()) return null
        return min(MAX_DISTANCE_M, max(MIN_DISTANCE_M, value))
    }

    fun normaliseName(value: String): String =
        value.trim().replace(Regex("\\s+"), " ").take(MAX_NAME_LENGTH)

    /** 步进器吸附：以 0.5kg 为最小刻度，消除二进制浮点残渣。 */
    fun snapHalfKg(value: Double): Double = (value * 2.0).roundToLong() / 2.0

    fun epleyOneRepMax(weightKg: Double?, reps: Int?): Double? {
        if (weightKg == null || reps == null || reps <= 0 || weightKg <= 0.0) return null
        return weightKg * (1.0 + reps / 30.0)
    }

    /** 切换输入串正负号："" -> "-"，"-" -> ""，"0" -> "-"，"-15" -> "15"，"15" -> "-15"。 */
    fun toggleWeightSign(raw: String): String = when {
        raw.isEmpty() -> "-"
        raw == "-" -> ""
        raw.startsWith('-') -> raw.drop(1)
        raw == "0" -> "-"
        else -> "-$raw"
    }

    /** 规范化带符号小数输入，仅保留可选前导 '-'、数字和最多一个 '.'。 */
    fun sanitizeSignedDecimal(raw: String, maxLength: Int = 7): String {
        val sb = StringBuilder()
        var hasDot = false
        for (c in raw) {
            when {
                c == '-' && sb.isEmpty() -> sb.append(c)
                c == '.' && !hasDot -> {
                    hasDot = true
                    sb.append(c)
                }
                c.isDigit() -> sb.append(c)
            }
            if (sb.length >= maxLength) break
        }
        return sb.toString()
    }

    fun formatWeight(value: Double?): String {
        if (value == null) return "待填"
        val rounded = snapHalfKg(value)
        return if (abs(rounded - rounded.toLong()) < 1e-9) rounded.toLong().toString() else rounded.toString()
    }
}
