package com.suyi.fit.domain

/** 动作主档的训练部位标签，用于洞察页分布统计。 */
enum class MuscleGroup(val label: String) {
    CHEST("胸"),
    BACK("背"),
    LEGS("腿臀"),
    SHOULDERS("肩"),
    ARMS("手臂"),
    CORE("核心"),
    FULL_BODY("全身"),
    OTHER("其他");

    companion object {
        fun from(raw: String?): MuscleGroup =
            entries.firstOrNull { it.name == raw } ?: OTHER
    }
}
