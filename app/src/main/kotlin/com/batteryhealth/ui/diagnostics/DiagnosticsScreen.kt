package com.batteryhealth.ui.diagnostics

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.batteryhealth.data.db.DiagnosticLogEntity
import com.batteryhealth.domain.health.CurrentPolarity
import com.batteryhealth.domain.health.CurrentScale
import com.batteryhealth.domain.health.PackTopology
import com.batteryhealth.domain.health.SensorSettings
import com.batteryhealth.ui.AppScreen
import com.batteryhealth.ui.ChoiceRow
import com.batteryhealth.ui.SectionCard
import com.batteryhealth.ui.containerViewModel
import com.batteryhealth.ui.settings.Amber
import java.text.DateFormat
import java.util.Date

@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val viewModel = containerViewModel {
        DiagnosticsViewModel(it.monitor, it.sensorSettingsStore, it.database.sampleDao(), it.lifecycleLog)
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val exportResult by viewModel.exportResult.collectAsStateWithLifecycle()
    val resolver = LocalContext.current.contentResolver
    val createFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) viewModel.export(resolver, uri)
    }

    AppScreen("Diagnostics", onBack) { padding ->
        val current = state ?: return@AppScreen
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionCard("Live sensors") {
                if (current.rows.isEmpty()) Text("The system reports no battery.") else SensorTable(current.rows)
            }
            SectionCard("Overrides") { Overrides(current.settings, viewModel::update) }
            SectionCard("Foreground service log") { ServiceLog(current.log) }
            SectionCard("Raw samples") {
                Button({ createFile.launch("battery-samples.csv") }) { Text("Export CSV") }
                exportResult?.let { Text(it) }
            }
        }
    }
}

@Composable
private fun SensorTable(rows: List<DiagnosticRow>) {
    ValueRow("Raw", "Normalized", MaterialTheme.colorScheme.onSurfaceVariant)
    rows.forEach { row ->
        Column {
            Text(row.label, style = MaterialTheme.typography.labelLarge)
            ValueRow(row.raw, row.normalized, if (row.warning) Amber else MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun ValueRow(raw: String, normalized: String, color: Color) {
    val style = MaterialTheme.typography.bodyMedium
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(raw, Modifier.weight(1f), style = style)
        Text(normalized, Modifier.weight(2f), style = style, color = color)
    }
}

@Composable
private fun Overrides(settings: SensorSettings, update: ((SensorSettings) -> SensorSettings) -> Unit) {
    Text("Current unit")
    ChoiceRow(
        listOf(null to "Auto", CurrentScale.MILLIAMPS to "mA", CurrentScale.MICROAMPS to "µA"),
        settings.scaleOverride,
    ) { choice -> update { it.copy(scaleOverride = choice) } }
    Text("Raw sign while charging")
    ChoiceRow(
        listOf(
            null to "Auto",
            CurrentPolarity.POSITIVE_CHARGING to "Positive",
            CurrentPolarity.NEGATIVE_CHARGING to "Negative",
        ),
        settings.polarityOverride,
    ) { choice -> update { it.copy(polarityOverride = choice) } }
    Text("Battery cells")
    ChoiceRow(listOf(false to "Single", true to "Dual"), settings.isDualCell) { choice ->
        update { it.copy(isDualCell = choice) }
    }
    if (settings.isDualCell) {
        Text("Dual-cell values")
        ChoiceRow(
            listOf(PackTopology.AUTO to "Auto 2×", PackTopology.ALREADY_SCALED to "Already scaled"),
            settings.topology,
        ) { choice -> update { it.copy(topology = choice) } }
    }
    Text(
        "A wrong cell setting makes power, mAh and health wrong by 2×.",
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun ServiceLog(log: List<DiagnosticLogEntity>) {
    if (log.isEmpty()) Text("No events yet.")
    val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
    log.forEach {
        Text(
            "${format.format(Date(it.timestamp))}  ${it.message}",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
    }
}
