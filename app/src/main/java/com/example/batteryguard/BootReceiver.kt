package com.example.batteryguard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val prefs = context.getSharedPreferences(BatteryPrefsKeys.PREF_NAME, Context.MODE_PRIVATE)
            if (prefs.getBoolean(BatteryPrefsKeys.KEY_MONITOR_ENABLED, false)) {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, BatteryMonitorService::class.java)
                )
            }
        }
    }
}
