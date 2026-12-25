package com.batteryhealth.widget

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.batteryhealth.domain.health.Metric
import com.batteryhealth.service.Separator
import com.batteryhealth.ui.settings.SAMPLE_STATS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetTextTest {
    private val items = listOf(WidgetItem("-125 mA", "-125mA"), WidgetItem("7h 41m left", "7h41m"), WidgetItem("4.05 V", "4.05V"))
    private fun upTo(chars: Int): (String) -> Boolean = { it.length <= chars }

    @Test fun `a line shortens labels before it drops items`() {
        assertEquals("-125 mA • 7h 41m left", fitLine(items, " • ", 2, upTo(21)))
        assertEquals("-125mA • 7h41m", fitLine(items, " • ", 2, upTo(20)))
        assertEquals("-125 mA", fitLine(items, " • ", 2, upTo(13)))
        assertEquals("-125mA", fitLine(items, " • ", 2, upTo(6)))
        assertEquals("", fitLine(items, " • ", 2, upTo(5)))
        assertEquals("", fitLine(emptyList(), " • ", 2, upTo(99)))
    }

    @Test fun `grid puts two per row and gives a wide item its own row`() {
        assertEquals(listOf(listOf("-125 mA", "7h 41m left"), listOf("4.05 V")), gridRows(items, 4, upTo(11), upTo(24)))
        assertEquals(listOf(listOf("-125 mA"), listOf("7h 41m left"), listOf("4.05 V")), gridRows(items, 4, upTo(10), upTo(24)))
    }

    @Test fun `grid shortens wide items only when rows run out and never exceeds the limit`() {
        assertEquals(listOf(listOf("-125 mA", "7h41m"), listOf("4.05 V")), gridRows(items, 2, upTo(10), upTo(24)))
        assertEquals(listOf(listOf("-125 mA", "7h41m")), gridRows(items, 1, upTo(10), upTo(24)))
        assertEquals(emptyList<List<String>>(), gridRows(items, 0, upTo(10), upTo(24)))
    }

    @Test fun `unknown metrics are left out and low accuracy health is tagged in both forms`() {
        val config = WidgetConfig(metrics = listOf(Metric.HEALTH, Metric.POWER))
        assertEquals(
            listOf(WidgetItem("Health ~95.0% (low data)", "H~95.0% low")),
            widgetItems(config, SAMPLE_STATS.copy(powerW = null)),
        )
        assertEquals("H~95.0% low", widgetItems(config.copy(compactLabels = true), SAMPLE_STATS).first().full)
        assertEquals("H95.0%", widgetItems(config, SAMPLE_STATS.copy(healthLowAccuracy = false)).first().short)
    }

    @Test fun `segments round but a battery that is not empty never looks empty`() {
        assertEquals(listOf(0, 1, 1, 2, 9, 10, 10), listOf(0.0, 1.0, 14.0, 15.0, 88.0, 95.0, 100.0).map { litSegments(it, 10) })
    }

    @Test fun `settings survive a round trip and damaged ones are repaired`() {
        assertEquals(WidgetConfig(), mutablePreferencesOf().toWidgetConfig())
        val custom = WidgetConfig(listOf(Metric.HEALTH, Metric.POWER), Separator.PIPE, compactLabels = true, opacityPercent = 0)
        val prefs = mutablePreferencesOf().apply { write(custom) }
        assertEquals(custom, prefs.toWidgetConfig())
        prefs.write(custom.copy(metrics = emptyList(), opacityPercent = 300))
        assertEquals(custom.copy(metrics = emptyList(), opacityPercent = 100), prefs.toWidgetConfig())
        prefs[stringPreferencesKey("metrics")] = "POWER,GONE,POWER"
        assertEquals(listOf(Metric.POWER), prefs.toWidgetConfig().metrics)
    }

    @Test fun `updates wait for the interval but show a plug change and screen on at once`() {
        val schedule = WidgetSchedule()
        fun due(second: Int, screenOn: Boolean = true, pluggedIn: Boolean = false) =
            schedule.isDue(second * 1_000L, 15_000, screenOn, pluggedIn)
        assertTrue(due(0))
        assertFalse(due(14))
        assertTrue(due(15))
        assertTrue(due(16, pluggedIn = true))
        assertFalse(due(17, pluggedIn = true))
        assertFalse(due(60, screenOn = false, pluggedIn = true))
        assertTrue(due(61, pluggedIn = true))
    }
}
