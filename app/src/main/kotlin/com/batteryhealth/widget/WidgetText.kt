package com.batteryhealth.widget

import com.batteryhealth.domain.health.LiveStats
import com.batteryhealth.domain.health.Metric
import com.batteryhealth.domain.health.formatMetric
import kotlin.math.roundToInt

/** One metric in its preferred form and in the short form for when that does not fit. */
data class WidgetItem(val full: String, val short: String)

fun widgetItems(config: WidgetConfig, stats: LiveStats): List<WidgetItem> = config.metrics.mapNotNull { metric ->
    val lowData = metric == Metric.HEALTH && stats.healthLowAccuracy
    val short = formatMetric(metric, stats, compact = true, DECIMALS)?.let { if (lowData) "$it low" else it }
    val full = if (config.compactLabels) short else formatMetric(metric, stats, compact = false, DECIMALS)
    if (full == null || short == null) null else WidgetItem(full, short)
}

/** As many leading items as [fits] allows on one line, at most [max]. Short labels go before dropping an item. */
fun fitLine(items: List<WidgetItem>, separator: String, max: Int, fits: (String) -> Boolean): String {
    for (count in minOf(max, items.size) downTo 1) {
        val shown = items.take(count)
        listOf(shown.map { it.full }, shown.map { it.short }).forEach { texts ->
            val line = texts.joinToString(separator)
            if (fits(line)) return line
        }
    }
    return ""
}

/**
 * Two items per row. One too wide for half a row gets a row of its own, unless that would push others past
 * [maxRows]; then all wide items use their short form.
 */
fun gridRows(
    items: List<WidgetItem>,
    maxRows: Int,
    fitsHalf: (String) -> Boolean,
    fitsRow: (String) -> Boolean,
): List<List<String>> {
    val roomy = pack(items.map { if (fitsRow(it.full)) it.full else it.short }, fitsHalf)
    if (roomy.size <= maxRows) return roomy
    return pack(items.map { if (fitsHalf(it.full)) it.full else it.short }.filter(fitsRow), fitsHalf).take(maxRows)
}

private fun pack(texts: List<String>, fitsHalf: (String) -> Boolean): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var open = false
    texts.forEach { text ->
        val half = fitsHalf(text)
        if (half && open) rows[rows.lastIndex] += text else rows += listOf(text)
        open = half && !open
    }
    return rows
}

/** Whole segments only. A battery that is not empty always shows at least one. */
fun litSegments(socPercent: Double, segments: Int): Int =
    if (socPercent <= 0) 0 else (socPercent / 100 * segments).roundToInt().coerceIn(1, segments)

private const val DECIMALS = 1
