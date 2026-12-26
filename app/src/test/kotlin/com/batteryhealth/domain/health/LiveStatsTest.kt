package com.batteryhealth.domain.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveStatsTest {
    private val stats = LiveStats(
        socPercent = 61.0, charging = false, currentMa = -125.4, powerW = -1.04, voltageMv = 4048.0,
        approximate = false, tempC = 27.64, avgCurrentMa = -340.0, percentPerHour = -5.25, timeLeftMs = 27_660_000,
        sessionMah = 812.4, sessionMs = 4_320_000, screenOnMs = 2_400_000, screenOffMs = 4_200_000,
        healthPercent = 95.0, healthLowAccuracy = false,
    )

    private fun full(m: Metric, s: LiveStats = stats) = formatMetric(m, s, compact = false, decimals = 1)
    private fun compact(m: Metric, s: LiveStats = stats) = formatMetric(m, s, compact = true, decimals = 1)

    @Test fun `full labels`() {
        val expected = mapOf(
            Metric.CURRENT_NOW to "-125 mA", Metric.POWER to "-1.0 W", Metric.TIME_LEFT to "7h 41m left",
            Metric.AVG_CURRENT to "avg -340 mA", Metric.AVG_PERCENT_PER_HOUR to "-5.3 %/h",
            Metric.MAH_USED to "812 mAh used", Metric.TEMPERATURE to "27.6 °C", Metric.VOLTAGE to "4.05 V",
            Metric.SOC to "61%", Metric.SESSION_TIMER to "Session 1h 12m",
            Metric.SCREEN_ON_OFF to "Screen on 40m, off 1h 10m", Metric.HEALTH to "Health 95.0%",
        )
        assertEquals(expected, Metric.entries.associateWith { full(it) })
    }

    @Test fun `compact labels`() {
        val expected = mapOf(
            Metric.CURRENT_NOW to "-125mA", Metric.POWER to "-1.0W", Metric.TIME_LEFT to "7h41m",
            Metric.AVG_CURRENT to "avg -340mA", Metric.AVG_PERCENT_PER_HOUR to "-5.3%/h",
            Metric.MAH_USED to "812mAh", Metric.TEMPERATURE to "27.6°C", Metric.VOLTAGE to "4.05V",
            Metric.SOC to "61%", Metric.SESSION_TIMER to "1h12m", Metric.SCREEN_ON_OFF to "40m/1h10m",
            Metric.HEALTH to "H95.0%",
        )
        assertEquals(expected, Metric.entries.associateWith { compact(it) })
    }

    @Test fun `charging wording and plus sign`() {
        val s = stats.copy(charging = true, currentMa = 707.0)
        assertEquals("+707 mA", full(Metric.CURRENT_NOW, s))
        assertEquals("7h 41m to full", full(Metric.TIME_LEFT, s))
        assertEquals("812 mAh added", full(Metric.MAH_USED, s))
    }

    @Test fun `a dual cell pack shows the 1S equivalent and says so`() {
        val s = stats.copy(charging = true, currentMa = 574.0, avgCurrentMa = -340.0, packMultiplier = 2.0)
        assertEquals("+1,148 mA (1S\u00A0eq)", full(Metric.CURRENT_NOW, s))
        assertEquals("+1148mA 1S", compact(Metric.CURRENT_NOW, s))
        assertEquals("avg -680 mA (1S\u00A0eq)", full(Metric.AVG_CURRENT, s))
        assertEquals("+574 mA pack · 2S", packCurrentDetail(574.0, 2.0))
    }

    @Test fun `a single cell shows plain mA and an unknown multiplier shows the pack value`() {
        assertEquals("-574 mA", currentLabel(-574.0, 1.0))
        assertNull(packCurrentDetail(-574.0, 1.0))
        assertEquals("-574 mA pack", currentLabel(-574.0, null))
        assertEquals("-574mA pack", currentLabel(-574.0, null, compact = true))
        assertNull(packCurrentDetail(-574.0, null))
    }

    @Test fun `time to full follows the recent current and not the average of the charge`() {
        val tracker = SessionTracker()
        // An hour at 5 %/h, then an hour at 10 %/h.
        for (s in 0..7200 step 30) {
            tracker.add(reading(s * 1000L, soc = 20.0 + if (s <= 3600) s / 720.0 else 5 + (s - 3600) / 360.0, currentMa = if (s <= 3600) 175.0 else 350.0))
        }
        val s = liveStats(reading(7_200_000, soc = 35.0, currentMa = 350.0), tracker.current, MahPerPercent(70.0, 70.0), health = null)
        assertEquals(7.5, s.percentPerHour!!, 1e-6)
        assertEquals(6.5, s.timeLeftMs!! / 3_600_000.0, 0.01)
    }

    @Test fun `values that round to zero have no sign`() {
        assertEquals("0 mA", full(Metric.CURRENT_NOW, stats.copy(currentMa = -0.4)))
        assertEquals("0.0 W", full(Metric.POWER, stats.copy(powerW = 0.04)))
    }

    @Test fun `whole volt readings are marked approximate`() {
        val s = stats.copy(approximate = true, voltageMv = 4000.0, powerW = 5.3)
        assertEquals("~4 V", full(Metric.VOLTAGE, s))
        assertEquals("~+5.3 W", full(Metric.POWER, s))
    }

    @Test fun `low data health is marked`() {
        val s = stats.copy(healthLowAccuracy = true)
        assertEquals("Health ~95.0% (low data)", full(Metric.HEALTH, s))
        assertEquals("H~95.0%", compact(Metric.HEALTH, s))
    }

    @Test fun `unknown values are left out`() {
        val empty = LiveStats(null, null, null, null, null, false, null)
        Metric.entries.forEach { assertNull(it.name, full(it, empty)) }
        assertNull(full(Metric.SCREEN_ON_OFF, stats.copy(screenOffMs = null)))
    }

    @Test fun `session values take the sign of the discharge`() {
        val tracker = SessionTracker()
        listOf(0L, 30_000L, 60_000L).forEach { tracker.add(reading(it, ChargeStatus.DISCHARGING, currentMa = -350.0)) }
        val s = liveStats(
            reading(60_000, ChargeStatus.DISCHARGING, currentMa = -350.0), tracker.current,
            MahPerPercent(70.0, 70.0), health = null,
        )
        assertEquals(-350.0, s.avgCurrentMa!!, 1e-9)
        assertEquals(-10.0, s.percentPerHour!!, 1e-9)
        assertEquals(5 * 3_600_000.0, s.timeLeftMs!!.toDouble(), 1.0)
        assertEquals(60_000L, s.screenOnMs)
        assertNull(s.healthPercent)
    }

    @Test fun `without a session only live values are known`() {
        val s = liveStats(reading(0, soc = null), session = null, mahPerPercent = null, health = null)
        assertEquals(1000.0, s.currentMa!!, 0.0)
        listOf(s.charging, s.avgCurrentMa, s.percentPerHour, s.timeLeftMs, s.sessionMs).forEach { assertNull(it) }
    }
}
