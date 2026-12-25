package com.batteryhealth.domain.health

import com.batteryhealth.domain.health.ChargeStatus.CHARGING
import com.batteryhealth.domain.health.ChargeStatus.DISCHARGING
import com.batteryhealth.domain.health.ChargeStatus.FULL
import com.batteryhealth.domain.health.ChargeStatus.NOT_CHARGING
import com.batteryhealth.domain.health.ChargeStatus.UNKNOWN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionIntegratorTest {
    private fun integrate(vararg samples: NormalizedReading, charging: Boolean = true) =
        SessionIntegrator(charging).apply { samples.forEach(::add) }.totals()

    private fun totals(
        soc: Double = 50.0,
        mah: Double = 3500.0,
        wh: Double = 13.0,
        gapMs: Long = 0,
        reliable: Boolean = true,
        unverified: Boolean = false,
        charging: Boolean = true,
    ) = SessionTotals(charging, 1000, gapMs, mah, wh, reliable, soc, null, null, null, unverified)

    @Test fun `trapezoid averages both ends and doubles charge for the dual cell pack`() {
        val t = integrate(reading(0, currentMa = 1000.0, soc = 50.0), reading(30_000, currentMa = 2000.0, soc = 51.0))
        assertEquals(2 * 1500 / 120.0, t.chargeMah, 1e-9)
        assertEquals(2 * 4.0 * 1.5 / 120, t.energyWh, 1e-9)
        assertEquals(1500.0, t.avgCurrentMa!!, 1e-9)
        assertEquals(1.0, t.coveredSoc, 0.0)
        assertEquals(0L, t.gapMs)
        assertEquals(16.0, t.peakW!!, 1e-9)
    }

    @Test fun `energy does not depend on how the cells are reported`() {
        val cell = integrate(reading(0), reading(10_000))
        val pack = integrate(
            reading(0, voltageMv = 8000.0, multiplier = 1.0),
            reading(10_000, voltageMv = 8000.0, multiplier = 1.0),
        )
        assertEquals(cell.energyWh, pack.energyWh, 1e-12)
    }

    @Test fun `discharge totals are positive`() {
        val t = integrate(
            reading(0, DISCHARGING, soc = 51.0, currentMa = -600.0),
            reading(30_000, DISCHARGING, soc = 50.0, currentMa = -600.0),
            charging = false,
        )
        assertEquals(10.0, t.chargeMah, 1e-9)
        assertEquals(0.04, t.energyWh, 1e-9)
        assertEquals(1.0, t.coveredSoc, 0.0)
        assertEquals(600.0, t.avgCurrentMa!!, 1e-9)
        assertEquals(4.8, t.peakW!!, 1e-9)
        assertFalse(t.saturationUnverified)
    }

    @Test fun `net drain on a weak charger reduces charge`() {
        val t = integrate(reading(0, currentMa = -200.0), reading(30_000, currentMa = -200.0))
        assertTrue(t.chargeMah < 0)
        assertFalse(t.qualifiesForHealth)
    }

    @Test fun `30 s is continuous and longer is a gap`() {
        assertEquals(0L, integrate(reading(0), reading(30_000)).gapMs)
        val gap = integrate(reading(0, soc = 50.0), reading(30_001, soc = 55.0))
        assertEquals(30_001L, gap.gapMs)
        assertEquals(1.0, gap.gapRatio, 0.0)
        assertEquals(0.0, gap.chargeMah, 0.0)
        assertEquals(0.0, gap.coveredSoc, 0.0)
        assertNull(gap.avgCurrentMa)
        assertFalse(gap.energyReliable)
    }

    @Test fun `clock moving backwards never integrates`() {
        val t = integrate(reading(10_000), reading(5_000), reading(5_000), reading(10_000))
        assertEquals(5_000L, t.durationMs)
        assertEquals(0L, t.gapMs)
        assertEquals(2 * 1000 * 5.0 / 3600, t.chargeMah, 1e-9)
    }

    @Test fun `a status break is a gap but FULL continues the charge`() {
        listOf(DISCHARGING, NOT_CHARGING, UNKNOWN).forEach {
            assertEquals(it.name, 20_000L, integrate(reading(0), reading(10_000, it), reading(20_000)).gapMs)
        }
        assertEquals(0L, integrate(reading(0), reading(10_000, FULL)).gapMs)
        assertEquals(10_000L, integrate(reading(0, FULL), reading(10_000, FULL), charging = false).gapMs)
    }

    @Test fun `missing current multiplier or SoC is a gap`() {
        listOf(
            reading(10_000, currentMa = null),
            reading(10_000, multiplier = null),
            reading(10_000, soc = null),
        ).forEach {
            assertEquals(10_000L, integrate(reading(0), it).gapMs)
            assertEquals(10_000L, integrate(it, reading(20_000)).gapMs)
        }
    }

    @Test fun `coarse or missing voltage keeps charge but marks energy unreliable`() {
        listOf(reading(10_000, lowPrecision = true), reading(10_000, voltageMv = null)).forEach {
            val t = integrate(reading(0), it)
            assertFalse(t.energyReliable)
            assertTrue(t.chargeMah > 0)
        }
        assertTrue(integrate(reading(0), reading(10_000)).energyReliable)
    }

    @Test fun `up to 5 percent coarse voltage is tolerated`() {
        fun session(steps: Int) = integrate(
            *Array(steps + 1) { reading(it * 1000L, lowPrecision = it == 0) },
        )
        assertTrue(session(20).energyReliable)
        assertFalse(session(19).energyReliable)
    }

    @Test fun `empty and single sample sessions are zero`() {
        listOf(integrate(), integrate(reading(0))).forEach {
            assertEquals(0L, it.durationMs)
            assertEquals(0.0, it.gapRatio, 0.0)
            assertNull(it.avgCurrentMa)
            assertNull(it.capacityEstimate(0))
        }
    }

    @Test fun `peak temperature is tracked and missing values ignored`() {
        val t = integrate(reading(0, tempC = 31.0), reading(1000, tempC = null), reading(2000, tempC = 29.0))
        assertEquals(31.0, t.peakTempC!!, 0.0)
        assertNull(integrate(reading(0, tempC = null)).peakTempC)
    }

    @Test fun `100 percent needs a FULL report to be verified`() {
        assertTrue(integrate(reading(0, soc = 99.0), reading(1000, soc = 100.0)).saturationUnverified)
        assertFalse(integrate(reading(0, soc = 100.0), reading(1000, FULL, soc = 100.0)).saturationUnverified)
        assertFalse(integrate(reading(0, soc = 99.0)).saturationUnverified)
    }

    @Test fun `qualifying starts at 25 percent and needs positive charge`() {
        assertNotNull(totals(soc = 25.0).capacityEstimate(0))
        assertNull(totals(soc = 24.9).capacityEstimate(0))
        assertNull(totals(mah = 0.0).capacityEstimate(0))
        assertNull(totals(charging = false).capacityEstimate(0))
    }

    @Test fun `capacity energy and weight follow the SoC fraction`() {
        val e = totals(soc = 50.0, mah = 3500.0, wh = 13.0).capacityEstimate(7)!!
        assertEquals(CapacityEstimate(7, 7000.0, 26.0, 0.25), e)
        assertNull(totals(reliable = false).capacityEstimate(0)!!.energyWh)
        assertNull(totals(wh = 0.0).capacityEstimate(0)!!.energyWh)
    }

    @Test fun `gaps above 5 percent and unverified saturation reduce weight`() {
        assertEquals(0.25, totals(gapMs = 50).capacityEstimate(0)!!.weight, 0.0)
        assertEquals(0.225, totals(gapMs = 100).capacityEstimate(0)!!.weight, 1e-12)
        assertEquals(0.125, totals(unverified = true).capacityEstimate(0)!!.weight, 0.0)
        assertEquals(0.1125, totals(gapMs = 100, unverified = true).capacityEstimate(0)!!.weight, 1e-12)
    }
}
