package com.suyi.fit.data.backup

/**
 * 陷阱 2 防护：v1 的练习 ID 是"会话内槽位 ID"（如 d1-a1 / plan:day-1:d1-a1），
 * 不是跨日追踪的规范动作主档 ID。这里给出显式映射表；
 * 表内没有的自定义动作走确定性哈希主键，保证重复导入仍落到同一条主档。
 */
object LegacySlotMap {

    private val SLOT_TO_MASTER: Map<String, String> = mapOf(
        "d1-a1" to "ex_kneeling_shoulder_circle",
        "d1-a2" to "ex_incline_db_press",
        "d1-a3" to "ex_single_arm_db_row_bench",
        "d1-b1" to "ex_single_arm_landmine_press",
        "d1-b2" to "ex_chin_up_isometric_hold",
        "d2-1-1" to "ex_plate_power_clean",
        "d2-2-1" to "ex_heel_elevated_squat",
        "d2-3-1" to "ex_db_rdl",
        "d2-4-1" to "ex_bulgarian_split_squat",
        "d3-warm-1" to "ex_kneeling_shoulder_brake",
        "d3-a1" to "ex_standing_bb_ohp",
        "d3-a2" to "ex_single_arm_cable_pulldown",
        "d3-b1" to "ex_elevated_pushup_isometric",
        "d3-b2" to "ex_wide_chest_supported_row",
        "d3-b3" to "ex_half_kneeling_hay_bale_rotation",
        "d4-1-1" to "ex_db_single_arm_snatch",
        "d4-2-1" to "ex_hex_bar_deadlift_low",
        "d4-3-1" to "ex_single_leg_rdl_b_stance",
        "d4-4-1" to "ex_copenhagen_plank",
        "d4-4-2" to "ex_single_arm_farmer_carry"
    )

    private val DAY_TO_V2: Map<String, String> = mapOf(
        "day-1" to "v2_day_1",
        "day-2" to "v2_day_2",
        "day-3" to "v2_day_3",
        "day-4" to "v2_day_4"
    )

    fun canonicalSlotId(v1ExerciseId: String): String =
        v1ExerciseId.substringAfterLast(':').trim().lowercase()

    fun resolveMasterId(v1ExerciseId: String, fallbackSeed: String): String {
        val slot = canonicalSlotId(v1ExerciseId)
        SLOT_TO_MASTER[slot]?.let { return it }
        val hashInput = if (slot.isNotEmpty()) slot else fallbackSeed
        val hash = hashInput.hashCode().toUInt().toString(16)
        return "ex_custom_" + hash
    }

    fun isKnownSlot(v1ExerciseId: String): Boolean = SLOT_TO_MASTER.containsKey(canonicalSlotId(v1ExerciseId))

    fun resolveDayId(v1DayId: String?): String {
        if (v1DayId == null) return "v2_imported"
        DAY_TO_V2[v1DayId]?.let { return it }
        if (v1DayId.startsWith("day-")) {
            val number = v1DayId.removePrefix("day-")
            if (number.isNotEmpty() && number.all { it.isDigit() }) return "v2_day_" + number
        }
        return v1DayId
    }
}
