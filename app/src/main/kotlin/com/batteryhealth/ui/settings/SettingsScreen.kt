package com.batteryhealth.ui.settings

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.batteryhealth.ui.AppScreen
import com.batteryhealth.widget.BatteryWidgetReceiver
import com.batteryhealth.widget.WidgetConfigActivity

@Composable
fun SettingsScreen(onBack: () -> Unit, onSetup: () -> Unit, onNotifications: () -> Unit, onDiagnostics: () -> Unit) {
    val context = LocalContext.current
    // Read again on every return, because widgets are added and removed outside the app.
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val widgetIds = remember(lifecycleState) {
        AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, BatteryWidgetReceiver::class.java)).sorted()
    }
    AppScreen("Settings", onBack) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            Entry("Setup", "Battery capacity, cells, sensor check, background use", onSetup)
            Entry("Notifications", "Turn monitoring on or off and choose what it shows", onNotifications)
            // The realme launcher offers no way to change a widget once it is placed.
            widgetIds.forEachIndexed { index, id ->
                Entry(
                    if (widgetIds.size == 1) "Widget" else "Widget ${index + 1}",
                    "Metrics, labels, opacity and refresh of the home screen widget",
                ) { context.startActivity(WidgetConfigActivity.intent(context, id)) }
            }
            Entry("Diagnostics", "Raw sensors, overrides, service log, CSV export", onDiagnostics)
        }
    }
}

@Composable
private fun Entry(title: String, text: String, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        supportingContent = { Text(text) },
    ) { Text(title) }
}
