package com.batteryhealth.ui.health

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.batteryhealth.data.db.SampleAverage
import com.batteryhealth.domain.health.BUCKET_C
import com.batteryhealth.domain.health.HealthSummary
import com.batteryhealth.domain.health.Provenance
import com.batteryhealth.domain.health.ResistanceTrend
import com.batteryhealth.domain.health.SanityRatio
import com.batteryhealth.domain.health.SohEstimate
import com.batteryhealth.domain.health.TrendPoint
import com.batteryhealth.domain.health.WearStats
import com.batteryhealth.domain.health.duration
import com.batteryhealth.domain.health.number
import com.batteryhealth.domain.health.signed
import com.batteryhealth.ui.CardColumn
import com.batteryhealth.ui.CardPair
import com.batteryhealth.ui.MetricCard
import com.batteryhealth.ui.ProvenanceBadge
import com.batteryhealth.ui.SectionCard
import com.batteryhealth.ui.components.ChartSeries
import com.batteryhealth.ui.components.MetricChart
import com.batteryhealth.ui.components.SeriesChart
import com.batteryhealth.ui.components.SeriesStyle
import com.batteryhealth.ui.containerViewModel
import com.batteryhealth.ui.formatDateTime
import com.batteryhealth.ui.history.ChargeMoved
import com.batteryhealth.ui.history.socRange
import com.batteryhealth.ui.settings.Amber
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

@Composable
fun HealthScreen(onSetup: () -> Unit, modifier: Modifier = Modifier) {
    val viewModel = containerViewModel {
        HealthViewModel(
            it.monitor, it.database.sessionDao(), it.database.resistanceDao(), it.database.sampleDao(), it.design,
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val counter by viewModel.counter.collectAsStateWithLifecycle()
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val current = state ?: return
    CardColumn(modifier) {
        val summary = current.summary
        if (summary == null) {
            SectionCard("Design capacity needed") {
                Text("Health compares measured capacity with the capacity your battery had when new.")
                OutlinedButton(onSetup) { Text("Open setup") }
            }
        } else {
            summary.gate.warning?.let { LowDataBanner(it) }
            Headline(summary)
        }
        current.lastMeasurement?.let { session ->
            SectionCard("Last charge that counts, ${session.socRange()}") { ChargeMoved(session, counter) }
        }
        Counters(current)
        SectionCard("Battery health over time") { TrendChart(current.trend) }
        SectionCard("Recent charge profile") { Profiles(current, profile, viewModel::selectProfile) }
        SectionCard("Internal resistance") { Resistance(current.resistance, current.resistanceUnavailable) }
        SanityCard(current.sanity)
        WearCard(current.wear)
    }
}

@Composable
private fun LowDataBanner(text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = Amber, contentColor = Color.Black)) {
        Text(text, Modifier.fillMaxWidth().padding(16.dp), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun Headline(summary: HealthSummary) {
    val soh = summary.sohCharge
    val muted = if (summary.gate.lowAccuracy) 0.6f else 1f
    SectionCard("State of health") {
        Row(
            Modifier.fillMaxWidth().alpha(muted), Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
        ) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { ((soh?.percent ?: 0.0) / 100).coerceIn(0.0, 1.0).toFloat() },
                    modifier = Modifier.size(128.dp),
                    strokeWidth = 10.dp,
                )
                Text(soh?.let { "${number(it.percent, 1)}%" } ?: "—", style = MaterialTheme.typography.headlineSmall)
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ProvenanceBadge(summary.gate.provenance)
                Text(describe("By charge", soh))
                val trend = summary.trendPerMonth
                Text(
                    if (summary.gate.lowAccuracy) "Trend: needs more data"
                    else "Trend: ${trend?.let { "${signed(it, 2)} points per month" } ?: "—"}",
                )
            }
        }
        if (soh != null && soh.percent > 100) {
            Text(
                "Above 100% is normal for a fresh battery: cells are often made slightly larger than their typical capacity.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (soh != null && soh.sessionsRejected > 0) {
            Text(
                "${soh.sessionsUsed} charges used, ${soh.sessionsRejected} rejected as outlier${if (soh.sessionsRejected == 1) "" else "s"}.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun describe(label: String, soh: SohEstimate?): String {
    if (soh == null) return "$label: —"
    val error = soh.standardError?.let { " ± ${number(it, 1)}%" } ?: ""
    return "$label: ${number(soh.percent, 1)}%$error"
}

@Composable
private fun Counters(state: HealthState) {
    val cycles = state.raw?.cycleCount
    CardPair {
        MetricCard(
            "Full cycles measured", state.summary?.let { number(it.gate.efc, 2) }, Provenance.CALCULATED, Modifier.weight(1f),
            details = listOf("Since monitoring began"),
        )
        if (cycles != null) {
            MetricCard("Cycle count", "$cycles", Provenance.REPORTED, Modifier.weight(1f), listOf("From the phone"))
        }
    }
    state.raw?.chargeCounterUah?.let { uah ->
        MetricCard(
            "Charge counter (raw BMS)", "${number(uah / 1000.0, 0)} mAh", Provenance.REPORTED, Modifier.fillMaxWidth(),
            details = listOf("The phone's own counter. It can disagree with the real capacity, so health never uses it."),
        )
    }
}

@Composable
private fun TrendChart(trend: List<TrendPoint>) {
    // Without outliers: one bad session would squash the rest into a flat line.
    val accepted = trend.filter { it.mean != null }
    if (accepted.size < 2) {
        Text("Appears after two charges of at least 25%.")
        return
    }
    val start = accepted.first().timestampMs
    val first = Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault())
    fun series(style: SeriesStyle, y: (TrendPoint) -> Double) =
        ChartSeries(accepted.map { (it.timestampMs - start) / MS_PER_DAY to y(it) }, style)
    SeriesChart(
        listOf(
            series(SeriesStyle.BAND_TOP) { it.mean!! + it.standardError },
            series(SeriesStyle.BAND_BOTTOM) { it.mean!! - it.standardError },
            series(SeriesStyle.LINE) { it.mean!! },
            series(SeriesStyle.DOTS) { it.percent },
        ),
        formatX = { x -> first.plusMinutes((x * 1440).toLong()).format(DAY) },
        formatY = { "${number(it, 1)}%" },
    )
    Text(
        "Dots: single charges. Line: weighted mean of the last 5. Band: ± standard error. Outliers are not shown.",
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun Profiles(state: HealthState, samples: List<SampleAverage>, onSelect: (Long) -> Unit) {
    if (state.profiles.isEmpty()) {
        Text("Appears after a charge of at least 5%.")
        return
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        state.profiles.forEach { session ->
            FilterChip(
                selected = session.id == state.selectedProfile,
                onClick = { onSelect(session.id) },
                label = { Text(formatDateTime(session.startTimestamp)) },
            )
        }
    }
    MetricChart(samples, formatX = { "${number(it, 0)}%" })
    Text("By battery level", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Resistance(trend: ResistanceTrend?, unavailable: Boolean) {
    if (unavailable) {
        Text("Unavailable on this device — voltage updates too slowly for reliable resistance readings.")
        return
    }
    val byDay = trend?.byDay.orEmpty()
    val latest = byDay.lastOrNull()
    if (latest != null) {
        Text("${number(latest.second, 0)} mΩ", style = MaterialTheme.typography.titleLarge)
        ProvenanceBadge(Provenance.ESTIMATED)
    }
    if (byDay.size < 2) {
        Text("The trend appears after two days with current jumps at 20–80% charge and a similar temperature.")
        return
    }
    val first = byDay.first().first
    val points = byDay.map { (day, value) -> ChronoUnit.DAYS.between(first, day).toDouble() to value }
    SeriesChart(
        listOf(ChartSeries(points), ChartSeries(points, SeriesStyle.DOTS)),
        formatX = { first.plusDays(it.toLong()).format(DAY) },
        formatY = { number(it, 1) },
    )
    Text(
        "Daily median for one cell in mΩ at ${trend!!.bucketC}–${trend.bucketC + BUCKET_C} °C. Only the change over time means something.",
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun SanityCard(sanity: SanityRatio?) {
    SectionCard("Charge / discharge check") {
        if (sanity == null) {
            Text("Appears after 25% of charging and 25% of discharging.")
            return@SectionCard
        }
        Text(number(sanity.eta, 2), style = MaterialTheme.typography.titleLarge)
        ProvenanceBadge(Provenance.CALCULATED)
        if (sanity.warning) {
            Text(
                "Outside 0.90–1.08. Likely causes: missed samples in deep sleep, a wrong dual-cell setting, or a wrong current unit.",
                color = Amber,
            )
        } else {
            Text("Within 0.90–1.08, as expected. The sensors agree with each other.")
        }
    }
}

@Composable
private fun WearCard(wear: WearStats) {
    SectionCard("Wear and stress") {
        ProvenanceBadge(Provenance.CALCULATED)
        Text("Charging above 35 °C: ${duration(wear.chargingAbove35Ms, false)}")
        Text("Charging above 40 °C: ${duration(wear.chargingAbove40Ms, false)}")
        Text("Above 80% charge: ${duration(wear.above80SocMs, false)}")
        Text("These habits age a battery. They never change the health figure.", style = MaterialTheme.typography.bodySmall)
    }
}

private const val MS_PER_DAY = 86_400_000.0
private val DAY = DateTimeFormatter.ofPattern("d MMM")
