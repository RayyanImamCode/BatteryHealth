package com.batteryhealth.ui.components

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.Zoom
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisGuidelineComponent
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.layer.CartesianLayerPadding
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.rememberDefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.ProvideVicoTheme
import com.patrykandpatrick.vico.compose.common.component.rememberShapeComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import com.patrykandpatrick.vico.compose.common.data.ExtraStore
import com.patrykandpatrick.vico.compose.m3.common.rememberM3VicoTheme

/** BAND_TOP must come right before BAND_BOTTOM: the second paints the card colour over the area below the band. */
enum class SeriesStyle { LINE, DOTS, BAND_TOP, BAND_BOTTOM }

/** [points] are (x, y), sorted by x, with no repeated x. */
data class ChartSeries(val points: List<Pair<Double, Double>>, val style: SeriesStyle = SeriesStyle.LINE)

/**
 * Fits all data into the width without scrolling. Every series needs at least one point and together they need two
 * different x values. The number and styles of [series] must not change; wrap the call in key() if they do.
 */
@Composable
fun SeriesChart(
    series: List<ChartSeries>,
    formatX: (Double) -> String,
    formatY: (Double) -> String,
    height: Dp = 180.dp,
    showAxes: Boolean = true,
    minXStep: Double = 1.0,
) {
    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(series) {
        producer.runTransaction {
            lineModel { series.forEach { s -> series(s.points.map { it.first }, s.points.map { it.second }) } }
        }
    }
    val currentFormatX by rememberUpdatedState(formatX)
    val hasBand = series.any { it.style == SeriesStyle.BAND_TOP }
    ProvideVicoTheme(rememberM3VicoTheme()) {
        CartesianChartHost(
            chart = rememberCartesianChart(
                rememberLineCartesianLayer(
                    lineProvider = LineCartesianLayer.LineProvider.series(series.map { line(it.style) }),
                    rangeProvider = PaddedRange,
                ),
                startAxis = if (showAxes) {
                    VerticalAxis.rememberStart(
                        valueFormatter = CartesianValueFormatter { _, value, _ -> formatY(value) },
                        // The band's mask would cut the lines apart.
                        guideline = if (hasBand) null else rememberAxisGuidelineComponent(),
                        itemPlacer = remember { VerticalAxis.ItemPlacer.count({ 4 }) },
                    )
                } else {
                    null
                },
                bottomAxis = if (showAxes) {
                    HorizontalAxis.rememberBottom(
                        valueFormatter = CartesianValueFormatter { _, value, _ -> currentFormatX(value) },
                        guideline = null,
                    )
                } else {
                    null
                },
                marker = if (showAxes && !hasBand) {
                    rememberDefaultCartesianMarker(
                        rememberTextComponent(MaterialTheme.typography.labelMedium.copy(MaterialTheme.colorScheme.onSurface)),
                    )
                } else {
                    null
                },
                // Room for half of the last x label, which is cut to "…" otherwise.
                layerPadding = { CartesianLayerPadding(unscalableStart = 8.dp, unscalableEnd = if (showAxes) 24.dp else 8.dp) },
                getXStep = { _, minX, maxX -> niceStep(maxX - minX, minXStep) },
            ),
            modelProducer = producer,
            scrollState = rememberVicoScrollState(scrollEnabled = false),
            zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content, minZoom = Zoom.Content),
            chartAreaHeight = height,
            animationSpec = null,
        )
    }
}

@Composable
private fun line(style: SeriesStyle): LineCartesianLayer.Line {
    val color = MaterialTheme.colorScheme.primary
    val card = CardDefaults.cardColors().containerColor
    val hidden = LineCartesianLayer.LineFill.single(Fill(Color.Transparent))
    return when (style) {
        SeriesStyle.LINE -> LineCartesianLayer.rememberLine(
            fill = LineCartesianLayer.LineFill.single(Fill(color)),
            stroke = LineCartesianLayer.LineStroke.Continuous(2.dp),
            areaFill = null,
        )
        SeriesStyle.DOTS -> LineCartesianLayer.rememberLine(
            fill = hidden,
            areaFill = null,
            pointProvider = LineCartesianLayer.PointProvider.single(
                LineCartesianLayer.Point(rememberShapeComponent(Fill(color), CircleShape), 8.dp),
            ),
        )
        SeriesStyle.BAND_TOP -> LineCartesianLayer.rememberLine(
            fill = hidden,
            areaFill = LineCartesianLayer.AreaFill.single(Fill(color.copy(alpha = 0.22f))),
        )
        SeriesStyle.BAND_BOTTOM -> LineCartesianLayer.rememberLine(
            fill = hidden,
            areaFill = LineCartesianLayer.AreaFill.single(Fill(card)),
        )
    }
}

/** Zooms the y axis to the data instead of starting at zero: a voltage of 3.6 to 4.4 V would look flat. */
private object PaddedRange : CartesianLayerRangeProvider {
    override fun getMinY(minY: Double, maxY: Double, extraStore: ExtraStore) = minY - padding(minY, maxY)
    override fun getMaxY(minY: Double, maxY: Double, extraStore: ExtraStore) = maxY + padding(minY, maxY)
    private fun padding(minY: Double, maxY: Double) =
        if (maxY > minY) (maxY - minY) * 0.1 else maxOf(kotlin.math.abs(maxY) * 0.05, 0.1)
}

/** A round step that gives at most five labels over [range]. */
internal fun niceStep(range: Double, minStep: Double): Double {
    var step = minStep
    val factors = doubleArrayOf(2.0, 2.5, 2.0)
    var i = 0
    while (range / step > 5) step *= factors[i++ % factors.size]
    return step
}
