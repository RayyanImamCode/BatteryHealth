package com.batteryhealth.widget

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasContentDescription
import androidx.glance.testing.unit.hasText
import com.batteryhealth.ui.settings.SAMPLE_STATS
import org.junit.Test

class WidgetContentTest {
    /** Close to the real width of Roboto: 0.55 em per character. */
    private val textWidth = TextWidth { text, sizeSp, _ -> text.length * sizeSp * 0.55f }

    private fun check(size: DpSize, snapshot: WidgetSnapshot?, shown: List<String>, hidden: List<String> = emptyList(), fontScale: Float = 1f) =
        runGlanceAppWidgetUnitTest {
            setAppWidgetSize(size)
            provideComposable { WidgetContent(WidgetConfig(), snapshot, fontScale) { text, sp, bold -> textWidth.of(text, sp, bold) * fontScale } }
            shown.forEach { onNode(hasText(it)).assertExists() }
            hidden.forEach { onNode(hasText(it)).assertDoesNotExist() }
            if (snapshot != null) onNode(hasContentDescription("Battery 61 percent")).assertExists()
        }

    private val snapshot = WidgetSnapshot(SAMPLE_STATS, "12:00")

    @Test fun `compact shows percent and at most two metrics`() =
        check(DpSize(125.dp, 50.dp), snapshot, listOf("61%", "-1250mA • 11h41m"), listOf("-10.1", "12:00"), fontScale = 1.15f)

    @Test fun `medium shows a bold metric and a line with more`() =
        check(DpSize(310.dp, 50.dp), snapshot, listOf("61%", "-1250 mA", "11h 41m left • -10.1 W • 27.6 °C • 4.05 V"), listOf("12:00"))

    @Test fun `large shows every metric and the time of the reading`() = check(
        DpSize(310.dp, 150.dp), snapshot,
        listOf("61%", "12:00", "-1250 mA", "11h 41m left", "-10.1 W", "27.6 °C", "4.05 V", "-5.2 %/h", "Screen on 1h 11m, off 1h 11m", "Health ~95.0% (low data)"),
    )

    @Test fun `a lower large widget keeps the first metrics and drops the rest`() = check(
        DpSize(250.dp, 110.dp), snapshot, listOf("-1250 mA", "11h 41m left", "4.05 V", "-5.2 %/h"), listOf("Screen", "Health"),
    )

    @Test fun `the 4 by 2 size of the GT 7T shows every metric`() = check(
        DpSize(250.dp, 125.dp), snapshot,
        listOf("61%", "-1250 mA", "11h 41m left", "-10.1 W", "27.6 °C", "4.05 V", "-5.2 %/h", "1h11m/1h11m", "H~95.0% low"),
        fontScale = 1.15f,
    )

    @Test fun `the longer dual cell labels fit every size`() {
        val dual = WidgetSnapshot(SAMPLE_STATS.copy(packMultiplier = 2.0), "12:00")
        check(DpSize(191.dp, 71.dp), dual, listOf("61%", "-2500mA 1S • 11h41m"))
        check(DpSize(310.dp, 50.dp), dual, listOf("61%", "-2500mA 1S"))
        check(
            DpSize(250.dp, 125.dp), dual,
            listOf("61%", "11h 41m left", "-10.1 W", "27.6 °C", "4.05 V", "-5.2 %/h", "1h11m/1h11m", "H~95.0% low"),
            fontScale = 1.15f,
        )
    }

    @Test fun `without live readings no old value is shown`() =
        check(DpSize(310.dp, 150.dp), null, listOf("No live readings. Tap to open."), listOf("%"))
}
