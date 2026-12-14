package com.suyi.fit.data.backup

/** 导入结果：明确到"导入了几次训练、几组、认不出几个动作"，绝不吞错。 */
data class ImportReport(
    val sessionsImported: Int = 0,
    val setsImported: Int = 0,
    val duplicateSessions: Int = 0,
    val customExercises: Int = 0,
    val error: String? = null
) {
    val success: Boolean get() = error == null

    val summary: String
        get() = if (!success) {
            error ?: "导入失败"
        } else {
            "导入 " + sessionsImported + " 次训练 / " + setsImported + " 组" +
                (if (duplicateSessions > 0) "（跳过 " + duplicateSessions + " 次重复）" else "")
        }

    companion object {
        fun failure(message: String): ImportReport = ImportReport(error = message)
    }
}
