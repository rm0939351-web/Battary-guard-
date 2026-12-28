package com.example.batteryguard

import android.Manifest
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.util.Calendar
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    BatteryGuardScreen()
                }
            }
        }
    }
}

@Composable
fun BatteryGuardScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(BatteryPrefsKeys.PREF_NAME, Context.MODE_PRIVATE) }
    val snap by BatteryStateHolder.state.collectAsState()

    var monitorOn by remember { mutableStateOf(prefs.getBoolean(BatteryPrefsKeys.KEY_MONITOR_ENABLED, false)) }
    var chargeAlarmOn by remember { mutableStateOf(prefs.getBoolean(BatteryPrefsKeys.KEY_CHARGE_ALARM_ON, true)) }
    var targetPercent by remember { mutableFloatStateOf(prefs.getInt(BatteryPrefsKeys.KEY_TARGET_PERCENT, 80).toFloat()) }
    var tempAlarmOn by remember { mutableStateOf(prefs.getBoolean(BatteryPrefsKeys.KEY_TEMP_ALARM_ON, true)) }
    var tempLimit by remember { mutableFloatStateOf(prefs.getFloat(BatteryPrefsKeys.KEY_TEMP_LIMIT, 42f)) }
    var designMahInput by remember { mutableStateOf(prefs.getInt(BatteryPrefsKeys.KEY_DESIGN_MAH, 5000).toString()) }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        startMonitor(context)
        monitorOn = true
        prefs.edit().putBoolean(BatteryPrefsKeys.KEY_MONITOR_ENABLED, true).apply()
    }

    // Screen open ho to service band rehne par bhi 1-second live reading chale
    LaunchedEffect(Unit) {
        while (true) {
            BatteryStateHolder.update(BatteryHelper.readSnapshot(context))
            delay(1000L)
        }
    }

    val pm = remember { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    val ignoringOpt = pm.isIgnoringBatteryOptimizations(context.packageName)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("BatteryGuard", fontSize = 26.sp, fontWeight = FontWeight.Bold)

        // Hero Card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${snap.level}%", fontSize = 44.sp, fontWeight = FontWeight.Bold)
                    Column(horizontalAlignment = Alignment.End) {
                        Text(snap.statusText, fontWeight = FontWeight.SemiBold, color = Color(0xFF81C784))
                        Text(snap.pluggedType, fontSize = 13.sp)
                        Text("ETA: ${snap.etaText}", fontSize = 13.sp)
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MetricItem("Temp", "${"%.1f".format(snap.temperatureC)}°C")
                    MetricItem("Current", "${snap.currentMa.roundToInt()} mA")
                    MetricItem("Power", "${"%.1f".format(snap.powerWatts)} W")
                    MetricItem("Volt", "${"%.2f".format(snap.voltageMv / 1000f)} V")
                }
            }
        }

        // Background Monitor Toggle
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Live Monitor Service", fontWeight = FontWeight.Bold)
                    Text("App band hone par bhi alarm & notification chalega", fontSize = 12.sp)
                }
                Switch(
                    checked = monitorOn,
                    onCheckedChange = { checked ->
                        if (checked) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                startMonitor(context)
                                monitorOn = true
                                prefs.edit().putBoolean(BatteryPrefsKeys.KEY_MONITOR_ENABLED, true).apply()
                            }
                        } else {
                            context.stopService(Intent(context, BatteryMonitorService::class.java))
                            monitorOn = false
                            prefs.edit().putBoolean(BatteryPrefsKeys.KEY_MONITOR_ENABLED, false).apply()
                        }
                    }
                )
            }
        }

        if (!ignoringOpt) {
            OutlinedButton(
                onClick = {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    context.startActivity(intent)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Background Alarm ke liye Battery Optimization OFF karo")
            }
        }

        // Health & Age Card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Battery Health & Age", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("System Status: ${snap.healthText} (${snap.technology})")
                Text("Est. Health: ${snap.estimatedHealthPercent?.let { "~$it%" } ?: "Estimate ke liye 20%+ charge & mAh set karo"}")
                snap.cycleCount?.let { Text("Charge Cycles: $it") }
                Text("Battery Age: ${snap.batteryAgeText}")

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = designMahInput,
                        onValueChange = { designMahInput = it.filter(Char::isDigit).take(5) },
                        label = { Text("Battery mAh") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        val mah = designMahInput.toIntOrNull() ?: 5000
                        prefs.edit().putInt(BatteryPrefsKeys.KEY_DESIGN_MAH, mah.coerceAtLeast(1000)).apply()
                    }) {
                        Text("Save")
                    }
                }

                OutlinedButton(
                    onClick = {
                        val cal = Calendar.getInstance()
                        DatePickerDialog(
                            context,
                            { _, year, month, day ->
                                val picked = Calendar.getInstance().apply { set(year, month, day, 0, 0, 0) }
                                prefs.edit().putLong(BatteryPrefsKeys.KEY_PURCHASE_MILLIS, picked.timeInMillis).apply()
                            },
                            cal.get(Calendar.YEAR),
                            cal.get(Calendar.MONTH),
                            cal.get(Calendar.DAY_OF_MONTH)
                        ).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Phone Purchase Date Set Karo")
                }
            }
        }

        // Alarm Controls
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Manual Alarms", fontWeight = FontWeight.Bold, fontSize = 17.sp)

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Charge Alarm: ${targetPercent.roundToInt()}%")
                    Switch(checked = chargeAlarmOn, onCheckedChange = {
                        chargeAlarmOn = it
                        prefs.edit().putBoolean(BatteryPrefsKeys.KEY_CHARGE_ALARM_ON, it).apply()
                    })
                }
                Slider(
                    value = targetPercent,
                    onValueChange = {
                        targetPercent = it
                        prefs.edit().putInt(BatteryPrefsKeys.KEY_TARGET_PERCENT, it.roundToInt()).apply()
                    },
                    valueRange = 50f..100f
                )

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Overheat Alarm: ${tempLimit.roundToInt()}°C")
                    Switch(checked = tempAlarmOn, onCheckedChange = {
                        tempAlarmOn = it
                        prefs.edit().putBoolean(BatteryPrefsKeys.KEY_TEMP_ALARM_ON, it).apply()
                    })
                }
                Slider(
                    value = tempLimit,
                    onValueChange = {
                        tempLimit = it
                        prefs.edit().putFloat(BatteryPrefsKeys.KEY_TEMP_LIMIT, it).apply()
                    },
                    valueRange = 36f..50f
                )
            }
        }

        // Slow Charge Diagnostic
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Slow Charging Diagnosis", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                if (!snap.isPlugged) {
                    Text("Charger lagao—app live check karke batayega agar charging slow hui.")
                } else if (snap.slowChargeIssues.isEmpty()) {
                    Text("Sahi chal raha hai—abhi koi bada slow-charging issue nahi mila.", color = Color(0xFF81C784))
                } else {
                    snap.slowChargeIssues.forEach { issue ->
                        Text("• ${issue.title}", fontWeight = FontWeight.SemiBold, color = Color(0xFFFFB74D))
                        Text("Reason: ${issue.reason}", fontSize = 13.sp)
                        Text("Fix: ${issue.fix}", fontSize = 13.sp, color = Color(0xFF80CBC4))
                    }
                }
            }
        }

        // Fast Charging Tips
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Fast Charging Tips", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                snap.fastChargeTips.forEach { tip ->
                    Text("• $tip", fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun MetricItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Text(label, fontSize = 12.sp, color = Color.LightGray)
    }
}

private fun startMonitor(context: Context) {
    ContextCompat.startForegroundService(context, Intent(context, BatteryMonitorService::class.java))
}
