package com.batteryhealth.domain.health

import com.batteryhealth.domain.health.ChargeStatus.CHARGING
import com.batteryhealth.domain.health.ChargeStatus.DISCHARGING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StandbyTest {
    private val minute = 60_000L

    private fun off(minutes: Int, level: Double, status: ChargeStatus = DISCHARGING) =
        ScreenPoint(minutes * minute, level, status, screenOn = false)

    private fun on(minutes: Int, level: Double) = ScreenPoint(minutes * minute, level, DISCHARGING, screenOn = true)

    @Test fun `a span lasts until the screen comes on and may have long gaps`() {
        val points = listOf(on(0, 80.0), off(5, 80.0), off(6, 80.0), off(200, 78.0), on(245, 77.0), on(246, 77.0))
        assertEquals(listOf(StandbySpan(240 * minute, 3.0)), standbySpans(points))
    }

    @Test fun `spans need 60 minutes but no drop`() {
        assertEquals(emptyList<StandbySpan>(), standbySpans(listOf(off(0, 80.0), on(59, 78.0))))
        assertEquals(listOf(StandbySpan(60 * minute, 0.0)), standbySpans(listOf(off(0, 80.0), on(60, 80.0))))
    }

    @Test fun `any screen use splits a span`() {
        val points = listOf(off(0, 80.0), on(50, 80.0), off(51, 80.0), off(100, 79.0))
        assertEquals(emptyList<StandbySpan>(), standbySpans(points))
    }

    @Test fun `charging ends a span at the last discharging sample`() {
        val points = listOf(off(0, 80.0), off(70, 79.0), off(200, 79.0, CHARGING), off(300, 90.0, CHARGING))
        assertEquals(listOf(StandbySpan(70 * minute, 1.0)), standbySpans(points))
        assertEquals(emptyList<StandbySpan>(), standbySpans(emptyList()))
    }

    @Test fun `the rate is a ratio of sums and counts idle hours without a drop`() {
        val spans = listOf(StandbySpan(60 * minute, 0.0), StandbySpan(60 * minute, 1.0), StandbySpan(360 * minute, 3.0))
        assertEquals(0.5, standbyPercentPerHour(spans)!!, 1e-12)
    }

    @Test fun `the rate needs both 6 hours and 3 percent in total`() {
        assertNull(standbyPercentPerHour(emptyList()))
        assertNull(standbyPercentPerHour(listOf(StandbySpan(600 * minute, 2.0))))
        assertNull(standbyPercentPerHour(listOf(StandbySpan(360 * minute - 1, 3.0))))
        assertEquals(0.5, standbyPercentPerHour(listOf(StandbySpan(360 * minute, 3.0)))!!, 1e-12)
        assertEquals(0.5, standbyPercentPerHour(listOf(StandbySpan(180 * minute, 2.0), StandbySpan(180 * minute, 1.0)))!!, 1e-12)
    }
}
