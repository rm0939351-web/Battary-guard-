package com.example.batteryguard

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ChargeIssue(
    val title: String,
    val reason: String,
    val fix: String
)

data class BatterySnapshot(
    val level: Int = 0,
    val isCharging: Boolean = false,
    val isPlugged: Boolean = false,
    val statusText: String = "Checking...",
    val pluggedType: String = "Battery",
    val healthText: String = "Unknown",
    val technology: String = "Li-ion",
    val temperatureC: Float = 0f,
    val voltageMv: Int = 0,
    val currentMa: Float = 0f,
    val powerWatts: Float = 0f,
    val cycleCount: Int? = null,
    val etaText: String = "--",
    val estimatedHealthPercent: Int? = null,
    val batteryAgeText: String = "Purchase date set karo",
    val slowChargeIssues: List<ChargeIssue> = emptyList(),
    val fastChargeTips: List<String> = emptyList()
)

object BatteryPrefsKeys {
    const val PREF_NAME = "battery_guard_prefs"
    const val KEY_MONITOR_ENABLED = "monitor_enabled"
    const val KEY_TARGET_PERCENT = "target_percent"
    const val KEY_CHARGE_ALARM_ON = "charge_alarm_on"
    const val KEY_TEMP_LIMIT = "temp_limit_c"
    const val KEY_TEMP_ALARM_ON = "temp_alarm_on"
    const val KEY_DESIGN_MAH = "design_capacity_mah"
    const val KEY_PURCHASE_MILLIS = "purchase_date_millis"
}

object BatteryStateHolder {
    private val _state = MutableStateFlow(BatterySnapshot())
    val state: StateFlow<BatterySnapshot> = _state.asStateFlow()

    fun update(snapshot: BatterySnapshot) {
        _state.value = snapshot
    }
}
