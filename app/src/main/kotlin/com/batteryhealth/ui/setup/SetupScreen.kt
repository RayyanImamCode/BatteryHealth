package com.batteryhealth.ui.setup

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.batteryhealth.data.DeviceSpec
import com.batteryhealth.domain.health.ChargeStatus
import com.batteryhealth.domain.health.CurrentPolarity
import com.batteryhealth.domain.health.CurrentScale
import com.batteryhealth.domain.health.NormalizedReading
import com.batteryhealth.domain.health.SensorSettings
import com.batteryhealth.domain.health.currentLabel
import com.batteryhealth.domain.health.number
import com.batteryhealth.domain.health.packCurrentDetail
import com.batteryhealth.domain.health.signed
import com.batteryhealth.service.MonitorStarter
import com.batteryhealth.ui.AppScreen
import com.batteryhealth.ui.CardColumn
import com.batteryhealth.ui.ChoiceRow
import com.batteryhealth.ui.SectionCard
import com.batteryhealth.ui.containerViewModel
import com.batteryhealth.ui.settings.Amber

/** First launch when [onBack] is null, otherwise opened from Settings. */
@Composable
fun SetupScreen(onBack: (() -> Unit)?, onDone: () -> Unit) {
    val viewModel = containerViewModel {
        SetupViewModel(it.deviceSpec, it.profileStore, it.monitorSettingsStore, it.monitor, it.sensorSettingsStore)
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(saved) { if (saved) onDone() }

    AppScreen("Setup", onBack) { padding ->
        val current = state ?: return@AppScreen
        CardColumn(Modifier.padding(padding).imePadding()) {
            SectionCard("1. Your battery") { BatteryForm(current.form, viewModel.spec, viewModel::edit) }
            SectionCard("2. Battery cells") { CellChoice(current.form.dualCell, viewModel::setDualCell) }
            SectionCard("3. Sensor check") { Probe(current, viewModel::startProbe) }
            SectionCard("4. Keep monitoring alive") { SurvivalChecklist() }
            if (!current.form.complete) {
                Text("Fill in the capacity and choose the battery cells to continue.", color = Amber)
            }
            Button(
                {
                    viewModel.save(startMonitoring = true)
                    if (!current.monitoring) MonitorStarter.start(context)
                },
                Modifier.fillMaxWidth(), enabled = current.form.complete,
            ) { Text(if (current.monitoring) "Save" else "Save and start monitoring") }
            if (!current.monitoring) {
                TextButton({ viewModel.save(startMonitoring = false) }, Modifier.fillMaxWidth(), enabled = current.form.complete) {
                    Text("Save without monitoring")
                }
            }
        }
    }
}

@Composable
private fun BatteryForm(form: SetupForm, spec: DeviceSpec?, edit: ((SetupForm) -> SetupForm) -> Unit) {
    Text("${Build.MANUFACTURER} ${Build.MODEL}", style = MaterialTheme.typography.titleSmall)
    Text(
        when {
            spec == null -> "This phone is not in the built-in list. Look up the typical battery capacity and enter it."
            else -> "${spec.name}: ${capacity(spec.typicalMah, spec.energyWh)} typical. Please confirm."
        },
    )
    if (spec?.ratedMah != null) {
        Text(
            "Rated minimum: ${capacity(spec.ratedMah, spec.ratedWh)}. For reference only.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    NumberField("Design capacity (mAh)", form.mah, form.mahError.takeIf { form.mah.isNotBlank() }) { text ->
        edit { it.copy(mah = text) }
    }
    NumberField("Design energy (Wh), optional", form.wh, form.whError) { text -> edit { it.copy(wh = text) } }
}

private fun capacity(mah: Int, wh: Double?): String =
    "${number(mah.toDouble(), 0, grouped = true)} mAh" + (wh?.let { " / ${number(it, 2)} Wh" } ?: "")

@Composable
private fun NumberField(label: String, value: String, error: String?, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(),
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
    )
}

@Composable
private fun CellChoice(dual: Boolean?, onChoose: (Boolean) -> Unit) {
    Text("Does the battery have two cells?")
    ChoiceRow(listOf(true to "Yes, dual-cell", false to "No"), dual) { if (it != null) onChoose(it) }
    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)) {
        Text(
            "The wrong choice makes watts, mAh and health wrong by 2×. Charges recorded before a change keep their old " +
                "values, so delete them in History.",
            Modifier.padding(12.dp), fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun Probe(state: SetupState, onStart: () -> Unit) {
    val reading = state.reading
    if (reading == null) Text("The system reports no battery.") else ProbeReadings(reading)
    Text(calibration(state.settings), style = MaterialTheme.typography.bodySmall)
    val probe = state.probe
    if (probe != null) {
        val result = probe.result
        LinearProgressIndicator({ 1 - probe.secondsLeft / 30f }, Modifier.fillMaxWidth())
        Text("${if (result.sawCharging) "✓" else "○"} Charging seen")
        Text("${if (result.sawDischarging) "✓" else "○"} Discharging seen")
        Text(
            when {
                result.signSuspicious -> "The sign disagrees with the charging state. Set it in Settings, Diagnostics."
                result.confirmed -> "Confirmed: charging reads positive and discharging reads negative."
                probe.secondsLeft > 0 && !result.sawCharging -> "Now plug in the charger. ${probe.secondsLeft} s left."
                probe.secondsLeft > 0 -> "Now unplug the charger. ${probe.secondsLeft} s left."
                else -> "Only one direction seen. Run the check again and plug or unplug the charger once."
            },
            color = if (result.signSuspicious) Amber else MaterialTheme.colorScheme.onSurface,
        )
    }
    OutlinedButton(onStart, enabled = probe == null || probe.secondsLeft == 0) {
        Text(if (probe == null) "Start 30-second check" else "Check again")
    }
    Text(
        "This checks units and sign, not capacity. A phone reports charge in whole percent, so a test over a few percent " +
            "would be wrong by up to 40%. Health comes from full charges instead.",
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun ProbeReadings(reading: NormalizedReading) {
    val about = if (reading.voltage.lowPrecision) "~" else ""
    ProbeRow("", "Raw", "Corrected")
    ProbeRow("Voltage", reading.raw.rawVoltage?.toString(), reading.voltage.millivolts?.let { "$about${number(it / 1000, 3)} V" })
    ProbeRow("Current", reading.raw.rawCurrent?.toString(), reading.currentMa?.let { packCurrentDetail(it, reading.packMultiplier) ?: currentLabel(it, reading.packMultiplier) })
    ProbeRow("Power", null, reading.powerW?.let { "$about${signed(it, 2)} W" })
    val status = when (reading.raw.status) {
        ChargeStatus.CHARGING -> "Charging"
        ChargeStatus.DISCHARGING -> "Discharging"
        ChargeStatus.NOT_CHARGING -> "Plugged in, not charging"
        ChargeStatus.FULL -> "Full"
        ChargeStatus.UNKNOWN -> "Unknown"
    }
    ProbeRow("Status", null, status)
}

@Composable
private fun ProbeRow(label: String, raw: String?, corrected: String?) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f))
        Text(raw ?: "—", Modifier.weight(1f))
        Text(corrected ?: "—", Modifier.weight(1.4f))
    }
}

private fun calibration(settings: SensorSettings): String {
    val unit = when (settings.scaleOverride ?: settings.calibratedScale) {
        CurrentScale.MILLIAMPS -> "current in mA"
        CurrentScale.MICROAMPS -> "current in µA"
        null -> "current unit still unknown"
    }
    val sign = when (settings.polarityOverride ?: settings.calibratedPolarity) {
        CurrentPolarity.NEGATIVE_CHARGING -> "negative while charging"
        CurrentPolarity.POSITIVE_CHARGING -> "positive while charging"
        null -> "sign still unknown"
    }
    return "This phone reports: $unit, $sign."
}

@Composable
private fun SurvivalChecklist() {
    val context = LocalContext.current
    var notifications by remember { mutableStateOf(notificationsAllowed(context)) }
    var unrestricted by remember { mutableStateOf(ignoresBatteryOptimization(context)) }
    // The user changes these outside the app.
    LifecycleResumeEffect(Unit) {
        notifications = notificationsAllowed(context)
        unrestricted = ignoresBatteryOptimization(context)
        onPauseOrDispose {}
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifications = granted
        // After two refusals Android no longer shows the dialog.
        if (!granted) context.open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    }
    val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

    ChecklistItem("Allow notifications", "Shows the live battery notification.", notifications, "Allow") {
        if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    ChecklistItem(
        "Turn off battery optimization", "Open BatteryHealth in the list and allow unrestricted battery use.", unrestricted, "Open list",
    ) { context.open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    if (Build.MANUFACTURER.lowercase() in setOf("realme", "oppo", "oneplus")) {
        ChecklistItem(
            "Allow auto-launch and background activity",
            "In App info, open Battery usage. Turn on “Allow auto launch” and “Allow background activity”.",
            done = null, action = "Open app info",
        ) { context.open(appInfo) }
        ChecklistItem(
            "Lock the app in Recents", "Open Recents, tap the menu on the BatteryHealth card and choose Lock.", done = null,
        )
    } else {
        ChecklistItem(
            "Allow background use", "In App info, open Battery and choose Unrestricted.", done = null, action = "Open app info",
        ) { context.open(appInfo) }
    }
}

/** [done] null means Android does not tell apps the state. */
@Composable
private fun ChecklistItem(title: String, text: String, done: Boolean?, action: String? = null, onClick: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (done == true) "✓ $title" else title, style = MaterialTheme.typography.titleSmall)
            if (done != true) Text(text, style = MaterialTheme.typography.bodySmall)
        }
        if (action != null && done != true) OutlinedButton(onClick) { Text(action) }
    }
}

private fun notificationsAllowed(context: Context) = Build.VERSION.SDK_INT < 33 ||
    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private fun ignoresBatteryOptimization(context: Context) =
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

/** Some phones leave out a settings page; then nothing opens, and the text still says where to look. */
private fun Context.open(intent: Intent) {
    try {
        startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        android.util.Log.w("Setup", "no settings page for ${intent.action}", e)
    }
}
