package com.batteryhealth.service

import com.batteryhealth.domain.health.LiveStats
import com.batteryhealth.domain.health.Metric
import com.batteryhealth.ui.settings.move
import com.batteryhealth.ui.settings.toggle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationContentTest {
    private val stats = LiveStats(
        socPercent = 61.0, charging = false, currentMa = -125.0, powerW = -1.0, voltageMv = 4048.0,
        approximate = false, tempC = 27.6, timeLeftMs = 27_660_000,
    )
    private val all = Metric.entries.toList()

    @Test fun `collapsed joins metrics in order with the separator`() {
        assertEquals(NotificationContent("61%", listOf("-125mA • 7h41m")), collapsedContent(NotificationConfig(), stats))
        val config = NotificationConfig(
            collapsed = ViewConfig(null, "Phone", listOf(Metric.TIME_LEFT, Metric.HEALTH, Metric.CURRENT_NOW)),
            separator = Separator.SLASH,
            compactLabels = false,
        )
        assertEquals(NotificationContent("Phone", listOf("7h 41m left / -125 mA")), collapsedContent(config, stats))
    }

    @Test fun `expanded shows at most 3 full lines below its own header`() {
        val config = NotificationConfig(
            expanded = ViewConfig(Metric.TEMPERATURE, "", listOf(Metric.CURRENT_NOW, Metric.POWER, Metric.VOLTAGE, Metric.SOC)),
        )
        assertEquals(
            NotificationContent("27.6 °C", listOf("-125 mA", "-1.0 W", "4.05 V")),
            expandedContent(config, stats),
        )
    }

    @Test fun `before the first reading there is always text`() {
        listOf(collapsedContent(NotificationConfig(), null), expandedContent(NotificationConfig(), null)).forEach {
            assertEquals(NotificationContent("BatteryHealth", listOf("Waiting for the first reading")), it)
        }
    }

    @Test fun `blank or unknown header falls back to the app name and no metrics is an empty line`() {
        val blank = NotificationConfig(collapsed = ViewConfig(null, "  ", emptyList()))
        assertEquals(NotificationContent("BatteryHealth", listOf("")), collapsedContent(blank, stats))
        val unknown = NotificationConfig(collapsed = ViewConfig(Metric.HEALTH, "", emptyList()))
        assertEquals("BatteryHealth", collapsedContent(unknown, stats).header)
    }

    @Test fun `crop check compares measured width`() {
        val tenPerChar = { text: String -> text.length * 10f }
        assertFalse(willCrop("12345", 50f, tenPerChar))
        assertTrue(willCrop("123456", 50f, tenPerChar))
    }

    @Test fun `metrics can be toggled and moved but not past the ends`() {
        val metrics = all.take(3)
        assertEquals(listOf(all[1], all[0], all[2]), metrics.move(all[1], -1))
        assertEquals(listOf(all[0], all[2], all[1]), metrics.move(all[1], 1))
        assertEquals(metrics, metrics.move(all[0], -1))
        assertEquals(metrics, metrics.move(all[2], 1))
        assertEquals(metrics, metrics.move(all[5], 1))
        assertEquals(listOf(all[0], all[2]), metrics.toggle(all[1]))
        assertEquals(all.take(4), metrics.toggle(all[3]))
    }
}
