package com.batteryhealth.ui.history

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.batteryhealth.data.db.BatterySessionEntity
import com.batteryhealth.data.db.SessionType
import com.batteryhealth.domain.health.DesignCapacity
import com.batteryhealth.domain.health.Provenance
import com.batteryhealth.domain.health.number
import com.batteryhealth.ui.AppScreen
import com.batteryhealth.ui.CardColumn
import com.batteryhealth.ui.ProvenanceBadge
import com.batteryhealth.ui.SectionCard
import com.batteryhealth.ui.components.MetricChart
import com.batteryhealth.ui.containerViewModel
import com.batteryhealth.ui.formatDateTime

@Composable
fun SessionDetailScreen(id: Long, onBack: () -> Unit) {
    val viewModel = containerViewModel {
        SessionDetailViewModel(id, it.database.sessionDao(), it.database.sampleDao(), it.monitor.runningSessionId, it.design)
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val samples by viewModel.samples.collectAsStateWithLifecycle()
    val session = state?.session
    AppScreen(if (session?.type == SessionType.DISCHARGE) "Discharge" else "Charge", onBack) { padding ->
        val current = state ?: return@AppScreen
        val shown = current.session
        CardColumn(Modifier.padding(padding)) {
            SectionCard(shown.socRange()) {
                Text(formatDateTime(shown.startTimestamp) + " • " + shown.length())
                Text(shown.amounts())
                Text(shown.extremes(), style = MaterialTheme.typography.bodyMedium)
                if (shown.gapRatio > 0) Text("${number(shown.gapRatio * 100, 1)}% of the time had no usable samples")
                ProvenanceBadge(Provenance.CALCULATED)
            }
            if (shown.type == SessionType.CHARGE) SectionCard("Capacity from this charge") { Capacity(shown, current.design) }
            SectionCard("Graph") {
                MetricChart(samples, formatX = { "${number(it, 0)} min" })
            }
            if (!current.running) {
                OutlinedButton({ viewModel.setDeleted(!shown.userDeleted) }) {
                    Text(if (shown.userDeleted) "Restore session" else "Delete session")
                }
                if (shown.userDeleted) Text("Deleted. Health no longer counts it.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Capacity(session: BatterySessionEntity, design: DesignCapacity?) {
    val mah = session.estimatedCapacityMah
    if (mah == null) {
        Text("Needs a charge of at least 25% without large gaps in the samples.")
        return
    }
    val percent = design?.let { " (${number(mah / it.mah * 100, 1)}%)" }.orEmpty()
    Text("${number(mah, 0)} mAh$percent", style = MaterialTheme.typography.titleLarge)
    session.estimatedEnergyWh?.let { Text("${number(it, 2)} Wh") }
    ProvenanceBadge(Provenance.ESTIMATED)
    Text(
        "One charge alone is not precise. It can read above 100%, because typical capacity is an average, not a maximum.",
        style = MaterialTheme.typography.bodySmall,
    )
}
