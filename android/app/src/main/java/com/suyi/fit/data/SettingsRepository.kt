package com.suyi.fit.data

import android.content.Context
import com.suyi.fit.domain.PlateMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 本地偏好（SharedPreferences，零网络、零新依赖）。 */
data class FitnessSettings(
    val weeklyGoal: Int = 4,
    val barWeightKg: Double = 20.0,
    val availablePlatesKg: List<Double> = PlateMath.DEFAULT_PLATES,
    val keepScreenOnByDefault: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val trainingNotification: Boolean = false
) {
    fun normalized(): FitnessSettings = copy(
        weeklyGoal = weeklyGoal.coerceIn(1, 14),
        barWeightKg = barWeightKg.coerceIn(0.0, 50.0),
        availablePlatesKg = availablePlatesKg
            .filter { it > 0.0 }
            .map { it.coerceIn(0.25, 50.0) }
            .distinct()
            .sortedDescending()
            .ifEmpty { PlateMath.DEFAULT_PLATES },
        hapticsEnabled = hapticsEnabled,
        keepScreenOnByDefault = keepScreenOnByDefault
    )
}

class SettingsRepository(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<FitnessSettings> = _settings.asStateFlow()

    fun update(next: FitnessSettings) {
        val safe = next.normalized()
        _settings.value = safe
        prefs.edit()
            .putInt(KEY_WEEKLY_GOAL, safe.weeklyGoal)
            .putFloat(KEY_BAR_WEIGHT, safe.barWeightKg.toFloat())
            .putString(KEY_PLATES, safe.availablePlatesKg.joinToString(","))
            .putBoolean(KEY_KEEP_SCREEN_ON, safe.keepScreenOnByDefault)
            .putBoolean("trainingNotification", safe.trainingNotification)
            .putBoolean(KEY_HAPTICS, safe.hapticsEnabled)
            .apply()
    }

    fun setWeeklyGoal(value: Int) = update(_settings.value.copy(weeklyGoal = value))

    private fun load(): FitnessSettings {
        val plates = prefs.getString(KEY_PLATES, null)
            ?.split(",")
            ?.mapNotNull { it.trim().toDoubleOrNull() }
            ?.takeIf { it.isNotEmpty() }
            ?: PlateMath.DEFAULT_PLATES
        return FitnessSettings(
            weeklyGoal = prefs.getInt(KEY_WEEKLY_GOAL, 4),
            barWeightKg = prefs.getFloat(KEY_BAR_WEIGHT, 20f).toDouble(),
            availablePlatesKg = plates,
            keepScreenOnByDefault = prefs.getBoolean(KEY_KEEP_SCREEN_ON, false),
            trainingNotification = prefs.getBoolean("trainingNotification", false),
            hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, true)
        ).normalized()
    }

    private companion object {
        const val PREFS_NAME = "fit_settings"
        const val KEY_WEEKLY_GOAL = "weekly_goal"
        const val KEY_BAR_WEIGHT = "bar_weight"
        const val KEY_PLATES = "plates"
        const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        const val KEY_HAPTICS = "haptics"
    }
}
