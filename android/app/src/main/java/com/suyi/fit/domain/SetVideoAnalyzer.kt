package com.suyi.fit.domain

/** 仅分析用户选定的单组录像。结果需人工确认后才能写入训练记录。 */
fun interface SetVideoAnalyzer {
    suspend fun analyze(exerciseId: String, localVideoUri: String): List<RepObservation>
}

/** 时间均相对录像起点，关键点被遮挡时允许缺失角度或阶段边界。 */
data class RepObservation(
    val startMs: Long,
    val turnMs: Long?,
    val endMs: Long,
    val minJointAngleDegrees: Double?,
    val confidence: Double
)
