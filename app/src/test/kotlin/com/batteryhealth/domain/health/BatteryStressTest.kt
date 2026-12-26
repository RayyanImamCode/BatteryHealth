package com.batteryhealth.domain.health

import com.batteryhealth.domain.health.ChargeStatus.DISCHARGING
import org.junit.Assert.assertEquals
import org.junit.Test

class BatteryStressTest {
    private fun NormalizedReading.at(timeMs: Long) = copy(raw = raw.copy(timestampMs = timeMs))

    private fun wear(temp: Double? = 25.0, soc: Double? = 50.0, status: ChargeStatus = ChargeStatus.CHARGING) =
        WearStats().plus(reading(0, status, soc, tempC = temp), reading(10_000, status, soc, tempC = temp))

    @Test fun `hot charging time counts above each limit`() {
        assertEquals(WearStats(), wear(temp = 35.0))
        assertEquals(WearStats(chargingAbove35Ms = 10_000), wear(temp = 40.0))
        assertEquals(WearStats(chargingAbove35Ms = 10_000, chargingAbove40Ms = 10_000), wear(temp = 40.1))
    }

    @Test fun `heat counts only while charging but high SoC always counts`() {
        assertEquals(WearStats(above80SocMs = 10_000), wear(temp = 45.0, soc = 81.0, status = DISCHARGING))
        assertEquals(WearStats(), wear(soc = 80.0))
    }

    @Test fun `gaps and missing values add no wear`() {
        assertEquals(WearStats(), wear(temp = null, soc = null))
        val hot = reading(0, soc = 90.0, tempC = 45.0)
        assertEquals(WearStats(), WearStats().plus(hot, hot.at(30_001)))
        val once = WearStats().plus(hot, hot.at(10_000))
        assertEquals(WearStats(20_000, 20_000, 20_000), once.plus(hot, hot.at(10_000)))
    }
}
