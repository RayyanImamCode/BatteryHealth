package com.batteryhealth.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.batteryhealth.data.db.SampleAverage
import com.batteryhealth.domain.health.number
import com.batteryhealth.ui.ChoiceRow

private enum class SampleMetric(val unit: String, val decimals: Int, val value: (SampleAverage) -> Double?) {
    VOLTAGE("V", 2, { s -> s.voltageMv?.let { it / 1000 } }),
    CURRENT("mA pack", 0, { it.currentMa }),
    POWER("W", 1, { it.powerW }),
    TEMPERATURE("°C", 1, { it.tempC }),
}

/** One metric at a time: four units on one plot would need four y axes. */
@Composable
fun MetricChart(samples: List<SampleAverage>, formatX: (Double) -> String, minXStep: Double = 1.0) {
    var metric by rememberSaveable { mutableStateOf(SampleMetric.POWER) }
    ChoiceRow(SampleMetric.entries.map { it to it.unit }, metric) { metric = it }
    val points = samples.mapNotNull { s -> metric.value(s)?.let { s.x to it } }
    if (points.size < 2) {
        Text("Not enough samples for a graph.")
        return
    }
    key(metric) {
        SeriesChart(listOf(ChartSeries(points)), formatX, { number(it, metric.decimals) }, minXStep = minXStep)
    }
}
