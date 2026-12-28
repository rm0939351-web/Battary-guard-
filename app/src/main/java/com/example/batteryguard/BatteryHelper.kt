package com.example.batteryguard

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

object BatteryHelper {

    fun readSnapshot(context: Context): BatterySnapshot {
        val prefs = context.getSharedPreferences(BatteryPrefsKeys.PREF_NAME, Context.MODE_PRIVATE)
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

        val rawLevel = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val level = if (rawLevel >= 0 && scale > 0) (rawLevel * 100) / scale else 0

        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val health = intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)
            ?: BatteryManager.BATTERY_HEALTH_UNKNOWN
        val rawTemp = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val rawVolt = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val tech = intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY) ?: "Unknown"

        val isPlugged = plugged != 0
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING

        val statusText = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> if (isPlugged) "Plugged (Charge nahi ho raha)" else "Not charging"
            else -> "Unknown"
        }

        val pluggedType = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC Adapter"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB / PC Port"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            else -> "On Battery"
        }

        val healthText = when (health) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Weak / Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over Voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            else -> "Unknown"
        }

        val temperatureC = rawTemp / 10f
        val voltageMv = if (rawVolt in 1..20) rawVolt * 1000 else rawVolt

        // OEM auto-normalization: kuch phones uA dete hain, kuch mA
        val rawCurrent = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val currentMa = if (rawCurrent == Int.MIN_VALUE) {
            0f
        } else {
            val absVal = abs(rawCurrent.toFloat())
            if (absVal > 10_000f) absVal / 1000f else absVal
        }

        val powerWatts = (currentMa / 1000f) * (voltageMv / 1000f)

        val cycleCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val c = intent?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1) ?: -1
            if (c >= 0) c else null
        } else {
            null
        }

        val designMah = prefs.getInt(BatteryPrefsKeys.KEY_DESIGN_MAH, 5000).coerceAtLeast(1000)

        // ETA calculation: official Android API + fallback math
        val etaText = calculateEta(bm, isCharging, level, currentMa, designMah)

        // Rough battery health estimate (design capacity vs charge counter)
        val chargeCounterRaw = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val estHealth = if (chargeCounterRaw > 0 && chargeCounterRaw != Int.MIN_VALUE && level >= 20) {
            val counterMah = if (chargeCounterRaw > 20_000) chargeCounterRaw / 1000f else chargeCounterRaw.toFloat()
            val fullEstMah = counterMah / (level / 100f)
            val pct = ((fullEstMah / designMah.toFloat()) * 100f).roundToInt()
            if (pct in 30..105) pct.coerceAtMost(100) else null
        } else null

        val purchaseMillis = prefs.getLong(BatteryPrefsKeys.KEY_PURCHASE_MILLIS, 0L)
        val batteryAgeText = formatBatteryAge(purchaseMillis)

        val issues = diagnoseChargingIssues(
            isPlugged = isPlugged,
            isCharging = isCharging,
            status = status,
            plugged = plugged,
            level = level,
            temperatureC = temperatureC,
            currentMa = currentMa,
            powerWatts = powerWatts
        )

        val tips = listOf(
            "Original adapter aur thick fast-charging cable hi use karo.",
            "Charging ke waqt gaming ya heavy camera use band rakho—heat kam hogi.",
            "Agar phone garam ho jaye to back cover utaar kar thandi jagah rakho.",
            "Jaldi charge chahiye to Airplane Mode on ya Screen off rakho.",
            "Battery life badhane ke liye aam dinon me 20% se 80% ke beech charge rakho.",
            "Phone ke USB port me dhool jama ho to halke se saaf karwao."
        )

        return BatterySnapshot(
            level = level,
            isCharging = isCharging,
            isPlugged = isPlugged,
            statusText = statusText,
            pluggedType = pluggedType,
            healthText = healthText,
            technology = tech,
            temperatureC = temperatureC,
            voltageMv = voltageMv,
            currentMa = currentMa,
            powerWatts = powerWatts,
            cycleCount = cycleCount,
            etaText = etaText,
            estimatedHealthPercent = estHealth,
            batteryAgeText = batteryAgeText,
            slowChargeIssues = issues,
            fastChargeTips = tips
        )
    }

    private fun calculateEta(
        bm: BatteryManager,
        isCharging: Boolean,
        level: Int,
        currentMa: Float,
        designMah: Int
    ): String {
        if (!isCharging) return if (level >= 100) "Full" else "Charger lagao"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val sysMs = bm.computeChargeTimeRemaining()
            if (sysMs > 0) {
                return formatDuration(sysMs)
            }
        }

        if (currentMa < 50f) return "Calculating..."
        val remainingMah = ((100 - level) / 100f) * designMah
        val taperFactor = if (level >= 80) 1.25f else 1.05f
        val hours = (remainingMah / currentMa) * taperFactor
        val mins = (hours * 60f).roundToInt().coerceAtLeast(1)
        return "~" + formatDuration(mins * 60_000L)
    }

    private fun formatDuration(ms: Long): String {
        val totalMin = TimeUnit.MILLISECONDS.toMinutes(ms)
        val hrs = totalMin / 60
        val mins = totalMin % 60
        return when {
            hrs > 0 -> "${hrs}h ${mins}m"
            mins > 0 -> "${mins}m"
            else -> "<1m"
        }
    }

    private fun formatBatteryAge(purchaseMillis: Long): String {
        if (purchaseMillis <= 0L) return "Settings me purchase date daalo"
        val diffDays = TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - purchaseMillis).coerceAtLeast(0)
        val years = diffDays / 365
        val months = (diffDays % 365) / 30
        val days = (diffDays % 365) % 30
        return when {
            years > 0 -> "$years saal, $months mahine ($diffDays din)"
            months > 0 -> "$months mahine, $days din"
            else -> "$diffDays din purani"
        }
    }

    private fun diagnoseChargingIssues(
        isPlugged: Boolean,
        isCharging: Boolean,
        status: Int,
        plugged: Int,
        level: Int,
        temperatureC: Float,
        currentMa: Float,
        powerWatts: Float
    ): List<ChargeIssue> {
        if (!isPlugged || status == BatteryManager.BATTERY_STATUS_FULL) return emptyList()

        val list = mutableListOf<ChargeIssue>()

        if (status == BatteryManager.BATTERY_STATUS_NOT_CHARGING) {
            list.add(
                ChargeIssue(
                    title = "Charge ruk gaya hai",
                    reason = "Charger plugged hai par battery charge nahi le rahi (cable/port ya cutoff issue ho sakta hai).",
                    fix = "Cable aur socket badal kar check karo, port me dhool dekho aur phone restart karke try karo."
                )
            )
        }

        if (plugged == BatteryManager.BATTERY_PLUGGED_USB) {
            list.add(
                ChargeIssue(
                    title = "USB / slow power source",
                    reason = "Phone PC/USB port ya weak connection se lagbhag 2.5W–5W hi le raha hai.",
                    fix = "Direct wall socket me original fast AC adapter use karo."
                )
            )
        }

        if (temperatureC >= 40f) {
            list.add(
                ChargeIssue(
                    title = "Battery garam hai (${"%.1f".format(temperatureC)}°C)",
                    reason = "Overheating ki wajah se system ne safety ke liye charging speed kam kar di hai.",
                    fix = "Back cover utaaro, games/camera band karo aur phone ko hawa wali thandi jagah rakho."
                )
            )
        }

        if (level >= 80) {
            list.add(
                ChargeIssue(
                    title = "80%+ Trickle Charging zone",
                    reason = "80% ke baad battery health bachane ke liye charging naturally dheemi hoti hai.",
                    fix = "Ye normal behavior hai—koi fault nahi. Agar jaldi ho to 80–85% pe use kar sakte ho."
                )
            )
        } else if (isCharging && powerWatts in 0.2f..7.5f) {
            list.add(
                ChargeIssue(
                    title = "Kam wattage mil rahi hai (~${"%.1f".format(powerWatts)}W)",
                    reason = "Slow adapter, loose/damaged cable, ya background heavy apps ki wajah se net input kam hai.",
                    fix = "Doosri cable try karo, background apps close karo aur screen off karke dobara speed dekho."
                )
            )
        } else if (isCharging && currentMa in 1f..700f) {
            list.add(
                ChargeIssue(
                    title = "Charging current low hai (~${currentMa.roundToInt()} mA)",
                    reason = "Power input aur phone usage lagbhag takra rahe hain.",
                    fix = "Brightness kam karo, mobile data/hotspot off karo ya Airplane mode lagao."
                )
            )
        }

        return list
    }
}
