package com.suyi.fit.data

/** 已归档且用户选择计入的训练。原始记录仍可在时间轴查看、编辑和恢复。 */
internal const val COUNTED_SESSIONS =
    "(SELECT * FROM workout_sessions WHERE status IN ('COMPLETED','ABORTED') AND excluded_from_stats = 0)"

internal const val WORKING_SETS =
    "(SELECT * FROM logged_sets WHERE is_warmup = 0 AND session_id IN (SELECT id FROM $COUNTED_SESSIONS))"

// 清理旧版测试写入的缺省重量。无正式历史时回退到槽位计划值。
internal const val REFRESH_WEIGHT = """
    UPDATE exercises_master SET latest_weight_kg = (
        SELECT actual_weight_kg FROM $WORKING_SETS
        WHERE exercise_id = exercises_master.id AND actual_weight_kg IS NOT NULL
        ORDER BY completed_at DESC, id DESC LIMIT 1
    )
"""
internal const val REFRESH_EXCLUDED_WEIGHTS = REFRESH_WEIGHT + """
    WHERE id IN (SELECT exercise_id FROM logged_sets WHERE is_warmup = 0 AND session_id IN
        (SELECT id FROM workout_sessions WHERE excluded_from_stats = 1))
"""
