package com.batteryhealth.domain.health

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResistanceTest {
    private val base = reading(0, currentMa = 1000.0, voltageMv = 4000.0)
    private val step = reading(5_000, currentMa = 2000.0, voltageMv = 4060.0)

    private fun NormalizedReading.at(timeMs: Long) = copy(raw = raw.copy(timestampMs = timeMs), voltageSinceMs = timeMs)

    @Test fun `resistance is delta V over delta I in either direction`() {
        assertEquals(60.0, internalResistanceMohm(base, step)!!, 1e-9)
        assertEquals(60.0, internalResistanceMohm(step.at(0), base.at(5_000))!!, 1e-9)
    }

    @Test fun `2S gives one cell from cell or pack voltage and never uses the 1S equivalent`() {
        // Pack current rises by 1 A, cell voltage by 60 mV, pack voltage by 120 mV.
        assertEquals(2.0, step.packMultiplier!!, 0.0)
        assertEquals(60.0, internalResistanceMohm(base, step)!!, 1e-9)
        val packBase = reading(0, currentMa = 1000.0, voltageMv = 8000.0, multiplier = 1.0, scope = VoltageScope.PACK)
        val packStep = reading(5_000, currentMa = 2000.0, voltageMv = 8120.0, multiplier = 1.0, scope = VoltageScope.PACK)
        assertEquals(60.0, internalResistanceMohm(packBase, packStep)!!, 1e-9)
    }

    @Test fun `resistance needs at least 0_5 A`() {
        assertNotNull(internalResistanceMohm(base, reading(5_000, currentMa = 1500.0, voltageMv = 4030.0)))
        assertNull(internalResistanceMohm(base, reading(5_000, currentMa = 1499.0, voltageMv = 4030.0)))
    }

    private fun resistanceAt(soc: Double?, temp: Double?, laterTemp: Double? = temp) = internalResistanceMohm(
        base.copy(socPercent = soc, tempC = temp), step.copy(socPercent = soc, tempC = laterTemp),
    )

    @Test fun `resistance needs 20 to 80 percent and one temperature bucket`() {
        listOf(20.0, 80.0).forEach { assertNotNull(resistanceAt(it, 25.0)) }
        listOf(19.0, 81.0, null).forEach { assertNull(resistanceAt(it, 25.0)) }
        assertNotNull(resistanceAt(50.0, 25.0, 29.9))
        assertNull(resistanceAt(50.0, 29.9, 30.0))
        assertNull(resistanceAt(50.0, null))
        assertNull(internalResistanceMohm(base, step.copy(socPercent = 81.0)))
    }

    @Test fun `temperature buckets are 5 degrees wide`() {
        assertEquals(listOf(-5, 0, 20, 25, 25, 30), listOf(-0.1, 0.0, 24.9, 25.0, 29.9, 30.0).map(::temperatureBucket))
    }

    @Test fun `both voltages must be fresh`() {
        assertNotNull(internalResistanceMohm(base.at(10_000).copy(voltageSinceMs = 5_000), step.at(15_000)))
        assertNull(internalResistanceMohm(base.at(10_000).copy(voltageSinceMs = 4_999), step.at(15_000)))
        assertNull(internalResistanceMohm(base.at(10_000), step.at(20_000).copy(voltageSinceMs = 14_999)))
        assertNull(internalResistanceMohm(base.copy(voltageSinceMs = null), step))
        assertNull(internalResistanceMohm(base, step.copy(voltageSinceMs = null)))
    }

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

    @Test fun `trend uses daily medians of the bucket seen on most days`() {
        val day = 86_400_000L
        val points = listOf(
            ResistancePoint(day, 27.0, 62.0), ResistancePoint(day + 1, 26.0, 60.0), ResistancePoint(day + 2, 25.0, 90.0),
            ResistancePoint(0, 29.0, 58.0),
            ResistancePoint(0, 35.0, 40.0), ResistancePoint(1, 35.0, 40.0),
        )
        val expected = listOf(LocalDate.of(1970, 1, 1) to 58.0, LocalDate.of(1970, 1, 2) to 62.0)
        assertEquals(ResistanceTrend(25, expected), resistanceTrend(points, ZoneOffset.UTC))
        assertNull(resistanceTrend(emptyList(), ZoneOffset.UTC))
    }

    // --- voltage cadence ---

    /** A sample every 5 s; the voltage changes every [everyMs] and the current jumps every [jumpMs]. */
    private fun samples(everyMs: Long, jumpMs: Long, count: Int = 200) = (0 until count).map {
        val t = it * 5_000L
        VoltagePoint(t, 4000.0 + t / everyMs, if (t / jumpMs % 2 == 0L) 500.0 else 1000.0)
    }

    @Test fun `a fast voltage source is usable`() {
        val cadence = voltageCadence(samples(everyMs = 5_000, jumpMs = 20_000))
        assertEquals(5_000L, cadence.medianUpdateMs)
        assertEquals(0, cadence.staleJumps)
        assertTrue(cadence.jumps > 5)
        assertFalse(cadence.tooSlow)
    }

    @Test fun `the slow GT 7T voltage is not usable`() {
        val cadence = voltageCadence(samples(everyMs = 90_000, jumpMs = 20_000))
        assertEquals(90_000L, cadence.medianUpdateMs)
        assertTrue(cadence.tooSlow)
    }

    @Test fun `cadence limits`() {
        assertFalse(VoltageCadence(30_000, 0, 0).tooSlow)
        assertTrue(VoltageCadence(30_001, 0, 0).tooSlow)
        assertFalse(VoltageCadence(null, 10, 8).tooSlow)
        assertTrue(VoltageCadence(null, 10, 9).tooSlow)
        assertFalse("too few jumps to judge", VoltageCadence(null, 4, 4).tooSlow)
    }

    @Test fun `gaps and missing voltages are not updates`() {
        val points = listOf(
            VoltagePoint(0, 4000.0, 500.0), VoltagePoint(5_000, 4010.0, 500.0),
            VoltagePoint(35_001, 4020.0, 1500.0), VoltagePoint(40_000, null, 500.0), VoltagePoint(45_000, 4030.0, 1500.0),
        )
        assertEquals(VoltageCadence(null, 0, 0), voltageCadence(points))
        assertEquals(VoltageCadence(null, 0, 0), voltageCadence(emptyList()))
    }
}
