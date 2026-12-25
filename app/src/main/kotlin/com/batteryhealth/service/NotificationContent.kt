package com.batteryhealth.service

import com.batteryhealth.domain.health.LiveStats
import com.batteryhealth.domain.health.Metric
import com.batteryhealth.domain.health.formatMetric

enum class Separator(val text: String) { DOT(" • "), PIPE(" | "), SLASH(" / ") }

/** [headerMetric] null means the header shows [headerText]. [metrics] is in display order. */
data class ViewConfig(val headerMetric: Metric?, val headerText: String, val metrics: List<Metric>)

data class NotificationConfig(
    val collapsed: ViewConfig = ViewConfig(Metric.SOC, "", listOf(Metric.CURRENT_NOW, Metric.TIME_LEFT)),
    val expanded: ViewConfig =
        ViewConfig(Metric.SOC, "", listOf(Metric.POWER, Metric.TEMPERATURE, Metric.SESSION_TIMER)),
    val separator: Separator = Separator.DOT,
    val decimals: Int = 1,
    /** Collapsed view only; the expanded view has room for full labels. */
    val compactLabels: Boolean = true,
)

const val MAX_EXPANDED_LINES = 3

data class NotificationContent(val header: String, val lines: List<String>)

fun collapsedContent(config: NotificationConfig, stats: LiveStats?): NotificationContent {
    val items = stats?.let { s -> config.collapsed.metrics.mapNotNull { formatMetric(it, s, config.compactLabels, config.decimals) } }
    return NotificationContent(
        header = header(config.collapsed, config, stats),
        lines = listOf(items?.joinToString(config.separator.text) ?: WAITING),
    )
}

fun expandedContent(config: NotificationConfig, stats: LiveStats?): NotificationContent {
    val items = stats?.let { s ->
        config.expanded.metrics.take(MAX_EXPANDED_LINES).mapNotNull { formatMetric(it, s, compact = false, config.decimals) }
    }
    return NotificationContent(header(config.expanded, config, stats), items ?: listOf(WAITING))
}

private fun header(view: ViewConfig, config: NotificationConfig, stats: LiveStats?): String {
    val text = if (view.headerMetric == null) {
        view.headerText
    } else {
        stats?.let { formatMetric(view.headerMetric, it, compact = false, config.decimals) }
    }
    return text?.takeIf { it.isNotBlank() } ?: "BatteryHealth"
}

private const val WAITING = "Waiting for the first reading"

/** [measure] returns a width in pixels; on the device it is Paint.measureText. */
fun willCrop(text: String, availablePx: Float, measure: (String) -> Float): Boolean = measure(text) > availablePx
