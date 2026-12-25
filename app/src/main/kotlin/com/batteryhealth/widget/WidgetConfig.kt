package com.batteryhealth.widget

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.batteryhealth.data.enumOrNull
import com.batteryhealth.domain.health.Metric
import com.batteryhealth.service.Separator

/** Settings of one placed widget. [metrics] is in display order; small sizes show only the first ones. */
data class WidgetConfig(
    val metrics: List<Metric> = listOf(
        Metric.CURRENT_NOW, Metric.TIME_LEFT, Metric.POWER, Metric.TEMPERATURE,
        Metric.VOLTAGE, Metric.AVG_PERCENT_PER_HOUR, Metric.SCREEN_ON_OFF, Metric.HEALTH,
    ),
    val separator: Separator = Separator.DOT,
    /** Off still shortens labels where the full ones do not fit. */
    val compactLabels: Boolean = false,
    val opacityPercent: Int = 90,
)

/** The percentage is always shown next to the bar, so it is not offered again. */
val WIDGET_METRICS = Metric.entries - Metric.SOC

private val METRICS = stringPreferencesKey("metrics")
private val SEPARATOR = stringPreferencesKey("separator")
private val COMPACT = booleanPreferencesKey("compact_labels")
private val OPACITY = intPreferencesKey("opacity")

fun Preferences.toWidgetConfig(): WidgetConfig {
    val defaults = WidgetConfig()
    return WidgetConfig(
        metrics = this[METRICS]?.split(',')?.mapNotNull { enumOrNull<Metric>(it) }?.distinct() ?: defaults.metrics,
        separator = enumOrNull<Separator>(this[SEPARATOR]) ?: defaults.separator,
        compactLabels = this[COMPACT] ?: defaults.compactLabels,
        opacityPercent = (this[OPACITY] ?: defaults.opacityPercent).coerceIn(0, 100),
    )
}

fun MutablePreferences.write(config: WidgetConfig) {
    this[METRICS] = config.metrics.joinToString(",") { it.name }
    this[SEPARATOR] = config.separator.name
    this[COMPACT] = config.compactLabels
    this[OPACITY] = config.opacityPercent
}
