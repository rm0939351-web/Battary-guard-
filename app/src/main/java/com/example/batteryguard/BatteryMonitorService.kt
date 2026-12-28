package com.example.batteryguard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat

class BatteryMonitorService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var chargeAlarmFired = false
    private var tempAlarmFired = false

    private val monitorRunnable = object : Runnable {
        override fun run() {
            val snap = BatteryHelper.readSnapshot(this@BatteryMonitorService)
            BatteryStateHolder.update(snap)
            checkAlarms(snap)
            updateOngoingNotification(snap)
            handler.postDelayed(this, 1000L) // har 1 second me live update
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val snap = BatteryHelper.readSnapshot(this)
        BatteryStateHolder.update(snap)
        val notif = buildOngoingNotification(snap)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIF_ID_ONGOING,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIF_ID_ONGOING, notif)
        }

        handler.removeCallbacks(monitorRunnable)
        handler.post(monitorRunnable)
        return START_STICKY
    }

    private fun checkAlarms(snap: BatterySnapshot) {
        val prefs = getSharedPreferences(BatteryPrefsKeys.PREF_NAME, Context.MODE_PRIVATE)
        val chargeAlarmOn = prefs.getBoolean(BatteryPrefsKeys.KEY_CHARGE_ALARM_ON, true)
        val targetPercent = prefs.getInt(BatteryPrefsKeys.KEY_TARGET_PERCENT, 80)
        val tempAlarmOn = prefs.getBoolean(BatteryPrefsKeys.KEY_TEMP_ALARM_ON, true)
        val tempLimit = prefs.getFloat(BatteryPrefsKeys.KEY_TEMP_LIMIT, 42f)

        // Charge limit alarm (hysteresis ke saath taki baar-baar spam na ho)
        if (chargeAlarmOn && snap.isPlugged && snap.level >= targetPercent) {
            if (!chargeAlarmFired) {
                chargeAlarmFired = true
                fireAlarmNotification(
                    NOTIF_ID_CHARGE_ALARM,
                    "Battery ${snap.level}% pahunch gayi!",
                    "Target limit ($targetPercent%) complete ho gaya. Ab charger hata sakte ho."
                )
            }
        } else if (!snap.isPlugged || snap.level <= targetPercent - 2) {
            chargeAlarmFired = false
        }

        // Overheat alarm
        if (tempAlarmOn && snap.temperatureC >= tempLimit) {
            if (!tempAlarmFired) {
                tempAlarmFired = true
                fireAlarmNotification(
                    NOTIF_ID_TEMP_ALARM,
                    "Overheat Alert: ${"%.1f".format(snap.temperatureC)}°C",
                    "Phone garam ho raha hai (limit ${"%.0f".format(tempLimit)}°C). Charging/gaming roko."
                )
            }
        } else if (snap.temperatureC <= tempLimit - 2f) {
            tempAlarmFired = false
        }
    }

    private fun updateOngoingNotification(snap: BatterySnapshot) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID_ONGOING, buildOngoingNotification(snap))
    }

    private fun buildOngoingNotification(snap: BatterySnapshot): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val powerStr = if (snap.powerWatts > 0.1f) "${"%.1f".format(snap.powerWatts)}W" else "--"
        val title = "${snap.level}% • ${snap.statusText} • ${"%.1f".format(snap.temperatureC)}°C"
        val text = "Power: $powerStr | Current: ${snap.currentMa.toInt()} mA | ETA: ${snap.etaText}"

        return NotificationCompat.Builder(this, CHANNEL_ONGOING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun fireAlarmNotification(id: Int, title: String, message: String) {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this, id, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        val notif = NotificationCompat.Builder(this, CHANNEL_ALARM)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(message)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setSound(alarmUri)
            .setVibrate(longArrayOf(0, 600, 300, 600, 300, 800))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(id, notif)
    }

    private fun createChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val ongoing = NotificationChannel(
            CHANNEL_ONGOING,
            "Live Battery Monitor",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setSound(null, null)
            description = "Real-time battery meter notification"
        }

        val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val alarm = NotificationChannel(
            CHANNEL_ALARM,
            "Battery & Heat Alarms",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            enableVibration(true)
            setSound(alarmUri, attrs)
            description = "Target percentage aur overheat alerts"
        }

        nm.createNotificationChannel(ongoing)
        nm.createNotificationChannel(alarm)
    }

    override fun onDestroy() {
        handler.removeCallbacks(monitorRunnable)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ONGOING = "bg_ongoing_channel"
        private const val CHANNEL_ALARM = "bg_alarm_channel"
        private const val NOTIF_ID_ONGOING = 101
        private const val NOTIF_ID_CHARGE_ALARM = 201
        private const val NOTIF_ID_TEMP_ALARM = 202
    }
}
