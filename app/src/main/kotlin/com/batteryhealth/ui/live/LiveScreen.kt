package com.batteryhealth.ui.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.batteryhealth.data.db.BatterySessionEntity
import com.batteryhealth.data.db.SampleAverage
import com.batteryhealth.domain.health.ChargeStatus
import com.batteryhealth.domain.health.Metric
import com.batteryhealth.domain.health.Provenance
import com.batteryhealth.domain.health.currentLabel
import com.batteryhealth.domain.health.duration
import com.batteryhealth.domain.health.formatMetric
import com.batteryhealth.domain.health.number
import com.batteryhealth.domain.health.packCurrentDetail
import com.batteryhealth.domain.health.signed
import com.batteryhealth.ui.CardColumn
import com.batteryhealth.ui.CardPair
import com.batteryhealth.ui.ChoiceRow
import com.batteryhealth.ui.MetricCard
import com.batteryhealth.ui.ProvenanceBadge
import com.batteryhealth.ui.SectionCard
import com.batteryhealth.ui.components.BatteryBar
import com.batteryhealth.ui.components.ChartSeries
import com.batteryhealth.ui.components.SeriesChart
import com.batteryhealth.ui.containerViewModel
import com.batteryhealth.ui.formatDateTime

@Composable
fun LiveScreen(charging: Boolean, onNotifications: () -> Unit, modifier: Modifier = Modifier) {
    val viewModel = containerViewModel(if (charging) "charging" else "discharging") {
        LiveViewModel(
            charging, it.monitor, it.monitorSettingsStore.enabled, it.database.sessionDao(), it.database.sampleDao(), it.mahPerPercent,
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val current = state ?: return
    CardColumn(modifier) {
        Header(current, charging)
        if (!current.monitoring) {
            SectionCard("Monitoring is off") {
                Text("Turn it on to record sessions and measure battery health.")
                OutlinedButton(onNotifications) { Text("Open notification settings") }
            }
        }
        TimeChips(current, charging)
        LiveCards(current)
        SessionCards(current, charging, history)
    }
}

@Composable
private fun Header(state: LiveState, charging: Boolean) {
    val soc = state.stats.socPercent
    if (soc != null) BatteryBar(soc, charging = state.status == ChargeStatus.CHARGING)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) {
        Text(soc?.let { "${number(it, 0)}%" } ?: "—", style = MaterialTheme.typography.displayMedium)
        Column(horizontalAlignment = Alignment.End) {
            val left = state.timeLeft.combined?.let { duration(it, false) }
            Text(
                when {
                    state.status == ChargeStatus.FULL -> "Full"
                    !state.active(charging) -> if (charging) "Not charging" else "Not discharging"
                    left == null -> "Measuring…"
                    else -> "$left ${if (charging) "to full" else "left"}"
                },
                style = MaterialTheme.typography.titleMedium,
            )
            if (state.active(charging) && left != null) ProvenanceBadge(Provenance.ESTIMATED)
        }
    }
}

@Composable
private fun TimeChips(state: LiveState, charging: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val goal = if (charging) "Time to full" else "Time to empty"
        val condition = if (state.active(charging)) "" else if (charging) " if you plugged in now" else " if you unplugged now"
        Text(goal + condition, style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            TimeChip("Screen on", state.timeLeft.screenOn, Modifier.weight(1f))
            TimeChip(
                "Screen off", state.timeLeft.screenOff, Modifier.weight(1f),
                missing = if (state.collectingStandby) "Collecting standby data" else null,
            )
            TimeChip("Combined", state.timeLeft.combined, Modifier.weight(1f))
        }
    }
}

@Composable
private fun TimeChip(label: String, ms: Long?, modifier: Modifier, missing: String? = null) {
    Card(modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (missing != null) {
                Text(missing, style = MaterialTheme.typography.bodySmall)
            } else {
                Text(
                    ms?.let { duration(it, false) } ?: "—",
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun LiveCards(state: LiveState) {
    val stats = state.stats
    fun text(metric: Metric, decimals: Int = 1) = formatMetric(metric, stats, compact = false, decimals)
    CardPair {
        MetricCard(
            "Current", text(Metric.CURRENT_NOW), Provenance.REPORTED, Modifier.weight(1f),
            details = listOfNotNull(stats.currentMa?.let { packCurrentDetail(it, stats.packMultiplier) }),
        )
        MetricCard("Power", text(Metric.POWER, 2), Provenance.CALCULATED, Modifier.weight(1f))
    }
    CardPair {
        MetricCard(
            "Voltage", text(Metric.VOLTAGE, 2), Provenance.REPORTED, Modifier.weight(1f),
            details = if (state.doubled && stats.voltageMv != null) {
                listOf("One cell", "Pack ${number(stats.voltageMv * 2 / 1000, if (stats.approximate) 0 else 2)} V")
            } else {
                emptyList()
            },
        )
        MetricCard("Temperature", text(Metric.TEMPERATURE), Provenance.REPORTED, Modifier.weight(1f))
    }
}

@Composable
private fun SessionCards(state: LiveState, charging: Boolean, history: List<SampleAverage>) {
    val session = state.session
    if (session == null) {
        SectionCard(if (charging) "No charge recorded yet" else "No discharge recorded yet") {
            Text("Averages appear one minute after a session starts.")
        }
        return
    }
    val name = if (charging) "charge" else "discharge"
    Text(
        if (state.running) "This $name" else "Last $name, ${formatDateTime(session.startTimestamp)}",
        style = MaterialTheme.typography.titleMedium,
    )
    val sign = if (charging) 1 else -1
    val length = duration(session.endTimestamp - session.startTimestamp, false)
    val average = session.avgCurrentMa?.let { it * sign }
    val rate = state.percentPerHour?.let { "${signed(it * sign, 1)} %/h" }
    CardPair {
        MetricCard(
            "Average", average?.let { currentLabel(it, state.stats.packMultiplier) }, Provenance.CALCULATED, Modifier.weight(1f),
            details = listOfNotNull(average?.let { packCurrentDetail(it, state.stats.packMultiplier) }, rate.takeIf { !charging }),
        )
        MetricCard(
            if (charging) "Added" else "Used", "${number(session.integratedMah, 0)} mAh", Provenance.CALCULATED,
            Modifier.weight(1f),
            details = listOf("${if (charging) "Energy supplied" else "Energy used"}: ${number(session.integratedWh, 2)}\u00A0Wh", "in $length"),
        )
    }
    if (charging) {
        CardPair {
            MetricCard("Charge speed", rate, Provenance.CALCULATED, Modifier.weight(1f))
            MetricCard("Peak power", session.peakW?.let { "${number(it, 1)} W" }, Provenance.CALCULATED, Modifier.weight(1f))
        }
    } else {
        CardPair {
            ScreenCard("Screen on", session.screenOnMs, session.screenOnMeasuredMs, session.screenOnMah, Modifier.weight(1f))
            ScreenCard("Screen off", session.screenOffMs, session.screenOffMeasuredMs, session.screenOffMah, Modifier.weight(1f))
        }
    }
    Sparkline(session, history)
}

@Composable
private fun ScreenCard(title: String, elapsedMs: Long, measuredMs: Long, mah: Double, modifier: Modifier) {
    val average = if (measuredMs >= 60_000) "${number(mah * 3_600_000 / measuredMs, 0)} mAh per hour" else null
    MetricCard(
        title, "${number(mah, 0)} mAh", Provenance.CALCULATED, modifier,
        details = listOfNotNull("in ${duration(elapsedMs, false)}", average),
    )
}

@Composable
private fun Sparkline(session: BatterySessionEntity, history: List<SampleAverage>) {
    var power by rememberSaveable { mutableStateOf(false) }
    val points = history.mapNotNull { s -> (if (power) s.powerW else s.currentMa)?.let { s.x to it } }
    SectionCard(if (power) "Power" else "Current") {
        ChoiceRow(listOf(false to "mA pack", true to "W"), power) { power = it }
        if (points.size < 2) {
            Text("The graph appears after a few samples.")
            return@SectionCard
        }
        SeriesChart(listOf(ChartSeries(points)), { "" }, { "" }, height = 72.dp, showAxes = false)
        val low = points.minOf { it.second }
        val high = points.maxOf { it.second }
        val (unit, decimals) = if (power) "W" to 1 else "mA pack" to 0
        Text(
            "${signed(low, decimals)} to ${signed(high, decimals)} $unit since ${formatDateTime(session.startTimestamp)}",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
