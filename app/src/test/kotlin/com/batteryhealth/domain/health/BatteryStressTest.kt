package com.batteryhealth.domain.health

import com.batteryhealth.domain.health.ChargeStatus.DISCHARGING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryStressTest {
    private val base = reading(0, currentMa = 1000.0, voltageMv = 4000.0)
    private val step = reading(5_000, currentMa = 2000.0, voltageMv = 4060.0)

    @Test fun `resistance is delta V over delta I in either direction`() {
        assertEquals(60.0, internalResistanceMohm(base, step)!!, 1e-9)
        assertEquals(60.0, internalResistanceMohm(step.at(0), base.at(5_000))!!, 1e-9)
    }

    @Test fun `resistance needs at least 0_5 A`() {
        assertNotNull(internalResistanceMohm(base, reading(5_000, currentMa = 1500.0, voltageMv = 4030.0)))
        assertNull(internalResistanceMohm(base, reading(5_000, currentMa = 1499.0, voltageMv = 4030.0)))
    }

    @Test fun `resistance windows include their limits`() {
        listOf(40.0 to 22.0, 60.0 to 32.0).forEach { (soc, temp) ->
            assertNotNull(resistanceAt(soc, temp))
        }
        listOf(39.0 to 25.0, 61.0 to 25.0, 50.0 to 21.9, 50.0 to 32.1, null to 25.0, 50.0 to null).forEach { (s, t) ->
            assertNull(resistanceAt(s, t))
        }
        assertNull(internalResistanceMohm(base, step.copy(socPercent = 61.0)))
    }

    private fun resistanceAt(soc: Double?, temp: Double?) =
        internalResistanceMohm(base.copy(socPercent = soc, tempC = temp), step.copy(socPercent = soc, tempC = temp))

    @Test fun `resistance rejects unusable pairs`() {
        val bad = listOf(
            reading(30_001, currentMa = 2000.0, voltageMv = 4060.0),
            reading(5_000, currentMa = 2000.0, voltageMv = 4060.0, lowPrecision = true),
            reading(5_000, currentMa = 2000.0, voltageMv = 8060.0, scope = VoltageScope.PACK),
            reading(5_000, currentMa = 2000.0, voltageMv = null),
            reading(5_000, currentMa = null, voltageMv = 4060.0),
            reading(5_000, currentMa = 2000.0, voltageMv = 4000.0),
            reading(5_000, currentMa = 2000.0, voltageMv = 3990.0),
        )
        bad.forEach { assertNull(internalResistanceMohm(base, it)) }
        assertNull(internalResistanceMohm(base.copy(voltage = base.voltage.copy(lowPrecision = true)), step))
        assertNull(internalResistanceMohm(base.copy(voltage = base.voltage.copy(millivolts = null)), step))
        assertNull(internalResistanceMohm(base.copy(currentMa = null), step))
    }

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
