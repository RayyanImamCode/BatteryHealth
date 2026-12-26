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
import com.batteryhealth.domain.health.CounterDelta
import com.batteryhealth.domain.health.DesignCapacity
import com.batteryhealth.domain.health.Provenance
import com.batteryhealth.domain.health.number
import com.batteryhealth.domain.health.perPercent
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
    val counter by viewModel.counter.collectAsStateWithLifecycle()
    val samples by viewModel.samples.collectAsStateWithLifecycle()
    val session = state?.session
    AppScreen(if (session?.type == SessionType.DISCHARGE) "Discharge" else "Charge", onBack) { padding ->
        val current = state ?: return@AppScreen
        val shown = current.session
        CardColumn(Modifier.padding(padding)) {
            SectionCard(shown.socRange()) {
                Text(formatDateTime(shown.startTimestamp) + " • " + shown.length())
                Text(shown.extremes(), style = MaterialTheme.typography.bodyMedium)
                if (shown.gapRatio > 0) Text("${number(shown.gapRatio * 100, 1)}% of the time had no usable samples")
                ProvenanceBadge(Provenance.CALCULATED)
            }
            SectionCard("Charge moved") { ChargeMoved(shown, counter) }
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

/**
 * Our own integration next to the phone's charge counter. The two disagree on some phones and it is unknown which is
 * right, so both are shown and neither corrects the other.
 */
@Composable
internal fun ChargeMoved(session: BatterySessionEntity, counter: CounterDelta?) {
    val charging = session.type == SessionType.CHARGE
    fun perPercent(value: Double?) = value?.let { " • ${number(it, 1)} mAh/%" }.orEmpty()
    Text("Integrated Q: ${number(session.integratedMah, 0)} mAh" + perPercent(perPercent(session.integratedMah, session.coveredSoc)))
    Text("${if (charging) "Energy supplied" else "Energy used"}: ${number(session.integratedWh, 2)} Wh")
    ProvenanceBadge(Provenance.CALCULATED)
    if (counter == null) return
    Text("Counter Δ: ${number(counter.mah, 0)} mAh" + perPercent(counter.mahPerPercent))
    ProvenanceBadge(Provenance.REPORTED)
    Text(
        "REPORTED (BMS counter): the phone's own count, shown only as a cross-check. It is not the real capacity.",
        style = MaterialTheme.typography.bodySmall,
    )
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
    ProvenanceBadge(Provenance.ESTIMATED)
    Text(
        "One charge alone is not precise. It can read above 100%, because typical capacity is an average, not a maximum.",
        style = MaterialTheme.typography.bodySmall,
    )
}
