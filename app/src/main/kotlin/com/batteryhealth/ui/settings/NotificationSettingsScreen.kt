package com.batteryhealth.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.batteryhealth.R
import com.batteryhealth.domain.health.Metric
import com.batteryhealth.service.MAX_EXPANDED_LINES
import com.batteryhealth.service.MonitorStarter
import com.batteryhealth.service.NotificationConfig
import com.batteryhealth.service.Separator
import com.batteryhealth.service.ViewConfig
import com.batteryhealth.service.collapsedContent
import com.batteryhealth.service.expandedContent
import com.batteryhealth.ui.AppScreen
import com.batteryhealth.ui.ChoiceRow
import com.batteryhealth.ui.SectionCard
import com.batteryhealth.ui.containerViewModel

@Composable
fun NotificationSettingsScreen(onBack: () -> Unit) {
    val viewModel = containerViewModel { NotificationSettingsViewModel(it.monitorSettingsStore, it.monitor.live) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Monitoring runs either way; without the permission Android only hides the notification.
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        MonitorStarter.start(context)
    }

    AppScreen("Notifications", onBack) { padding ->
        val current = state ?: return@AppScreen
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SwitchRow("Enable persistent notification", "Also starts battery monitoring", current.enabled) { on ->
                viewModel.setEnabled(on)
                when {
                    !on -> MonitorStarter.stop(context)
                    Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                        context, Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED ->
                        askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else -> MonitorStarter.start(context)
                }
            }
            NotificationSections(current, viewModel::update)
        }
    }
}

@Composable
private fun NotificationSections(
    state: NotificationSettingsState,
    update: ((NotificationConfig) -> NotificationConfig) -> Unit,
) {
    val config = state.config
    SectionCard("Collapsed view") {
        NotificationPreview(collapsedContent(config, state.stats), "Will crop on minimized bar")
        SwitchRow("Auto-compact labels", "For example -125mA • 7h41m", config.compactLabels) { on ->
            update { it.copy(compactLabels = on) }
        }
        ViewEditor(config.collapsed, maxMetrics = Metric.entries.size) { change ->
            update { it.copy(collapsed = change(it.collapsed)) }
        }
    }
    SectionCard("Expanded view") {
        NotificationPreview(expandedContent(config, state.stats), "Will crop in the expanded view")
        Text("Up to $MAX_EXPANDED_LINES lines", style = MaterialTheme.typography.bodySmall)
        ViewEditor(config.expanded, maxMetrics = MAX_EXPANDED_LINES) { change ->
            update { it.copy(expanded = change(it.expanded)) }
        }
    }
    SectionCard("Format") {
        Text("Separator")
        ChoiceRow(Separator.entries.map { it to it.text.trim() }, config.separator) { choice ->
            update { it.copy(separator = choice) }
        }
        Text("Decimals")
        ChoiceRow((0..2).map { it to "$it" }, config.decimals) { choice -> update { it.copy(decimals = choice) } }
    }
}

@Composable
private fun ViewEditor(view: ViewConfig, maxMetrics: Int, change: ((ViewConfig) -> ViewConfig) -> Unit) {
    HeaderPicker(view, change)
    MetricPicker(view.metrics, Metric.entries, maxMetrics) { edit -> change { it.copy(metrics = edit(it.metrics)) } }
}

/** Reorderable checkbox list: the chosen [metrics] in their order, then the rest of [available]. */
@Composable
fun MetricPicker(
    metrics: List<Metric>,
    available: List<Metric>,
    maxMetrics: Int = available.size,
    change: ((List<Metric>) -> List<Metric>) -> Unit,
) {
    val full = metrics.size >= maxMetrics
    (metrics + (available - metrics.toSet())).forEach { metric ->
        val index = metrics.indexOf(metric)
        val checked = index >= 0
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).toggleable(checked, enabled = checked || !full, role = Role.Checkbox) {
                    change { it.toggle(metric) }
                }.padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked, onCheckedChange = null, enabled = checked || !full)
                Text(metric.label)
            }
            if (checked) {
                IconButton({ change { it.move(metric, -1) } }, enabled = index > 0) {
                    Icon(painterResource(R.drawable.ic_arrow_up), "Move ${metric.label} up")
                }
                IconButton({ change { it.move(metric, 1) } }, enabled = index < metrics.lastIndex) {
                    Icon(painterResource(R.drawable.ic_arrow_down), "Move ${metric.label} down")
                }
            }
        }
    }
}

@Composable
private fun HeaderPicker(view: ViewConfig, change: ((ViewConfig) -> ViewConfig) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }) { Text("Bold header: ${view.headerMetric?.label ?: "custom text"}") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            (listOf<Metric?>(null) + Metric.entries).forEach { metric ->
                DropdownMenuItem(
                    text = { Text(metric?.label ?: "Custom text") },
                    onClick = {
                        open = false
                        change { it.copy(headerMetric = metric) }
                    },
                )
            }
        }
    }
    if (view.headerMetric == null) {
        // Local copy: storage answers later than the keyboard types, which would move the cursor.
        var text by remember { mutableStateOf(view.headerText) }
        OutlinedTextField(
            value = text,
            onValueChange = { new ->
                text = new
                change { it.copy(headerText = new) }
            },
            label = { Text("Header text") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked, onCheckedChange = null)
    }
}
