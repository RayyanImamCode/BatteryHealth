package com.batteryhealth.widget

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.batteryhealth.BatteryHealthApp
import com.batteryhealth.R
import com.batteryhealth.domain.health.batteryBand
import com.batteryhealth.ui.MainActivity
import com.batteryhealth.ui.components.BATTERY_SEGMENTS
import com.batteryhealth.ui.components.color
import kotlin.math.roundToInt

class BatteryWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BatteryWidget()
}

/** [preview] replaces the live values, for the settings screen. */
class BatteryWidget(private val preview: WidgetSnapshot? = null) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(WIDGET_SIZES)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val shown = (context.applicationContext as BatteryHealthApp).container.widgets.shown
        val textWidth = paintTextWidth(context)
        val fontScale = context.resources.configuration.fontScale
        provideContent {
            val live by shown.collectAsState()
            WidgetContent(currentState<Preferences>().toWidgetConfig(), preview ?: live, fontScale, textWidth)
        }
    }
}

/** Width in dp of a text at a size in sp. */
fun interface TextWidth {
    fun of(text: String, sizeSp: Float, bold: Boolean): Float
}

private fun paintTextWidth(context: Context): TextWidth {
    val metrics = context.resources.displayMetrics
    val paint = Paint()
    return TextWidth { text, sizeSp, bold ->
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sizeSp, metrics)
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        paint.measureText(text) / metrics.density
    }
}

/**
 * Android shows the largest of these that fits the space the launcher gives. The realme launcher has five columns,
 * so cells are small there: 4 x 2 is about 264 x 127 dp.
 */
val WIDGET_SIZES = setOf(
    DpSize(110.dp, 50.dp), DpSize(125.dp, 50.dp), DpSize(150.dp, 50.dp),
    DpSize(250.dp, 50.dp), DpSize(310.dp, 50.dp),
    DpSize(250.dp, 110.dp), DpSize(250.dp, 125.dp), DpSize(310.dp, 125.dp), DpSize(310.dp, 150.dp),
)

@Composable
fun WidgetContent(config: WidgetConfig, snapshot: WidgetSnapshot?, fontScale: Float, textWidth: TextWidth) {
    val size = LocalSize.current
    val large = size.width >= 250.dp && size.height >= 110.dp
    val padding = if (large) 14.dp else 10.dp
    val alpha = config.opacityPercent / 100f
    val background = ColorProvider(Color(0xFFF5FBF7).copy(alpha = alpha), Color(0xFF0B0F0E).copy(alpha = alpha))
    Box(
        GlanceModifier.fillMaxSize().appWidgetBackground().background(background)
            .cornerRadius(16.dp).padding(padding, if (large) 6.dp else 4.dp).clickable(actionStartActivity<MainActivity>()),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (snapshot == null) {
            Text("No live readings. Tap to open.", style = style(TEXT_SP), maxLines = 2)
            return@Box
        }
        val items = widgetItems(config, snapshot.stats)
        val room = size.width - padding * 2
        fun fits(width: Dp, sp: Float = TEXT_SP): (String) -> Boolean = { textWidth.of(it, sp, bold = false) <= width.value }
        when {
            size.width < 250.dp -> {
                // Long values such as "-1250mA • 11h41m" need smaller text to keep both metrics.
                val both = items.take(2).joinToString(config.separator.text) { it.short }
                val sp = if (fits(room)(both)) TEXT_SP else SMALL_TEXT_SP
                Compact(snapshot, fitLine(items, config.separator.text, 2, fits(room, sp)), sp)
            }
            !large -> {
                val primary = items.firstOrNull()?.let { if (textWidth.of(it.full, SMALL_HEADER_SP, bold = true) <= 90) it.full else it.short }
                Medium(snapshot, primary, fitLine(items.drop(1), config.separator.text, 4, fits(room)))
            }
            else -> {
                val rows = ((size.height.value - 12 - HEADER_DP * fontScale) / (LARGE_TEXT_SP * 1.25f * fontScale)).toInt()
                Large(snapshot, gridRows(items, rows, fits((room - GAP) / 2, LARGE_TEXT_SP), fits(room, LARGE_TEXT_SP)))
            }
        }
    }
}

@Composable
private fun Compact(snapshot: WidgetSnapshot, line: String, lineSp: Float) {
    Column(GlanceModifier.fillMaxWidth()) {
        Header(snapshot, SMALL_HEADER_SP)
        if (line.isNotEmpty()) Text(line, style = style(lineSp), maxLines = 1)
    }
}

@Composable
private fun Medium(snapshot: WidgetSnapshot, primary: String?, line: String) {
    Column(GlanceModifier.fillMaxWidth()) {
        Header(snapshot, SMALL_HEADER_SP) {
            if (primary != null) Text(primary, GlanceModifier.padding(start = 12.dp), style(SMALL_HEADER_SP, bold = true), maxLines = 1)
        }
        if (line.isNotEmpty()) Text(line, style = style(TEXT_SP), maxLines = 1)
    }
}

@Composable
private fun Large(snapshot: WidgetSnapshot, rows: List<List<String>>) {
    // Equal weights spread the rows over whatever height the launcher really gives.
    Column(GlanceModifier.fillMaxSize()) {
        Header(snapshot, 22f, GlanceModifier.defaultWeight()) {
            Text(snapshot.time, GlanceModifier.padding(start = 12.dp), style(TEXT_SP, muted = true), maxLines = 1)
        }
        rows.forEach { row ->
            Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                row.forEachIndexed { index, text ->
                    if (index > 0) Spacer(GlanceModifier.width(GAP))
                    Text(text, GlanceModifier.defaultWeight(), style(LARGE_TEXT_SP), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun Header(
    snapshot: WidgetSnapshot,
    percentSp: Float,
    modifier: GlanceModifier = GlanceModifier,
    end: @Composable () -> Unit = {},
) {
    val soc = snapshot.stats.socPercent
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SegmentBar(soc, snapshot.stats.charging == true, GlanceModifier.defaultWeight())
        Text(
            soc?.let { "${it.roundToInt()}%" } ?: "—",
            GlanceModifier.padding(start = 8.dp), style(percentSp, bold = true), maxLines = 1,
        )
        end()
    }
}

/** Static on purpose: a home screen widget cannot animate smoothly. */
@Composable
private fun SegmentBar(socPercent: Double?, charging: Boolean, modifier: GlanceModifier) {
    val lit = socPercent?.let { litSegments(it, BATTERY_SEGMENTS) } ?: 0
    val litColor = socPercent?.let { batteryBand(it).color() } ?: Color.Transparent
    val description = "Battery ${socPercent?.roundToInt() ?: "unknown"} percent" + if (charging) ", charging" else ""
    Row(modifier.semantics { contentDescription = description }, verticalAlignment = Alignment.CenterVertically) {
        Row(
            GlanceModifier.defaultWeight().height(20.dp).background(ImageProvider(R.drawable.widget_battery_outline))
                .padding(start = 4.dp, top = 4.dp, end = 2.dp, bottom = 4.dp),
        ) {
            repeat(BATTERY_SEGMENTS) { index ->
                Box(GlanceModifier.defaultWeight().fillMaxHeight().padding(end = 2.dp)) {
                    val color = if (index < lit) ColorProvider(litColor) else UNLIT
                    Spacer(GlanceModifier.fillMaxSize().background(color).cornerRadius(3.dp))
                }
            }
        }
        Spacer(GlanceModifier.width(3.dp).height(9.dp).background(MUTED).cornerRadius(1.dp))
    }
}

private fun style(sizeSp: Float, bold: Boolean = false, muted: Boolean = false) = TextStyle(
    color = if (muted) MUTED else TEXT,
    fontSize = sizeSp.sp,
    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
)

private val TEXT = ColorProvider(Color(0xFF171D1B), Color(0xFFE0E4E1))
private val MUTED = ColorProvider(Color(0xFF3F4945), Color(0xFFAEB9B4))
private val UNLIT = ColorProvider(Color(0x26171D1B), Color(0x26E0E4E1))
private val GAP = 10.dp
private const val TEXT_SP = 12f
private const val LARGE_TEXT_SP = 13f
private const val SMALL_TEXT_SP = 10f

/** Header and one line of text must fit in 50 dp at the font scale of 1.15 that the GT 7T uses. */
private const val SMALL_HEADER_SP = 14f

/** Height of the large header line at normal font size. */
private const val HEADER_DP = 30
