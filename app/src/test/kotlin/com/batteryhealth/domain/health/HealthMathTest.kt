package com.batteryhealth.domain.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthMathTest {
    private val gt7t = DesignCapacity(7000.0, 26.81)
    private val month = 30L * 24 * 3_600_000

    private fun estimate(mah: Double, weight: Double = 0.25, time: Long = 0, wh: Double? = null) =
        CapacityEstimate(time, mah, wh, weight)

    private fun points(vararg percents: Double) = percents.map { SohPoint(0, it, 1.0) }

    // --- weighted statistics ---

    @Test fun `weighted mean and standard error match a hand calculation`() {
        val p = listOf(SohPoint(0, 90.0, 1.0), SohPoint(0, 96.0, 3.0))
        assertEquals(94.5, weightedMean(p), 1e-12)
        // variance = (1*20.25 + 3*2.25) / (4 - 10/4) = 18; SE = sqrt(18 * 10 / 16)
        assertEquals(3.3541019662, weightedStandardError(p, 94.5)!!, 1e-9)
    }

    @Test fun `equal weights give the usual standard error`() {
        // sample sd of 1, 2, 3 is 1, so SE is 1 / sqrt(3)
        assertEquals(0.5773502692, weightedStandardError(points(1.0, 2.0, 3.0), 2.0)!!, 1e-9)
        assertNull(weightedStandardError(points(95.0), 95.0))
    }

    @Test fun `long sessions dominate short ones`() {
        val s = summarizeHealth(listOf(estimate(7000.0, 0.64), estimate(5600.0, 0.0625)), 0.0, gt7t)
        assertEquals((0.64 * 100 + 0.0625 * 80) / 0.7025, s.sohCharge!!.percent, 1e-9)
    }

    // --- outliers ---

    @Test fun `MAD filter starts at 5 sessions`() {
        assertEquals(4, rejectOutliers(points(95.0, 95.5, 96.0, 40.0)).size)
        assertEquals(points(95.0, 95.5, 96.0, 94.5), rejectOutliers(points(95.0, 95.5, 96.0, 40.0, 94.5)))
    }

    @Test fun `MAD limit is 3 scaled deviations`() {
        // median 100, MAD 2, limit 8.8956
        assertEquals(5, rejectOutliers(points(98.0, 98.0, 100.0, 102.0, 108.89)).size)
        assertEquals(4, rejectOutliers(points(98.0, 98.0, 100.0, 102.0, 108.90)).size)
    }

    @Test fun `zero MAD keeps near identical sessions and still drops a bad one`() {
        assertEquals(6, rejectOutliers(points(95.0, 95.0, 95.0, 95.0, 95.0, 95.5)).size)
        assertEquals(5, rejectOutliers(points(95.0, 95.0, 95.0, 95.0, 95.0, 50.0)).size)
    }

    // --- summary ---

    @Test fun `SoH above 100 is not clamped`() {
        assertEquals(101.2, summarizeHealth(listOf(estimate(7084.0)), 0.0, gt7t).sohCharge!!.percent, 1e-9)
    }

    @Test fun `no sessions gives no number`() {
        val s = summarizeHealth(emptyList(), 0.0, gt7t)
        assertNull(s.sohCharge)
        assertNull(s.trendPerMonth)
        assertTrue(s.gate.lowAccuracy)
    }

    @Test fun `energy never changes health`() {
        val without = summarizeHealth(listOf(estimate(6650.0)), 0.0, DesignCapacity(7000.0, null))
        assertEquals(without, summarizeHealth(listOf(estimate(6650.0, wh = 30.0)), 0.0, gt7t))
    }

    // --- charge per percent ---

    @Test fun `mAh per percent is a ratio of sums per direction`() {
        val sessions = listOf(session(true, 3513.2, 56.0), session(false, 4372.9, 73.0), session(false, 60.0, 2.0))
        val scale = mahPerPercent(sessions, gt7t)
        assertEquals(3513.2 / 56, scale.of(charging = true)!!, 1e-9)
        assertEquals(4432.9 / 75, scale.of(charging = false)!!, 1e-9)
    }

    @Test fun `mAh per percent falls back to design only without measured sessions`() {
        val scale = mahPerPercent(listOf(session(false, 4372.9, 73.0)), gt7t)
        assertEquals(70.0, scale.charging!!, 0.0)
        assertEquals(59.9, scale.discharging!!, 0.01)
        assertEquals(70.0, mahPerPercent(listOf(session(false, 100.0, 2.9)), gt7t).discharging!!, 0.0)
        assertEquals(70.0, mahPerPercent(listOf(session(false, -100.0, 5.0)), gt7t).discharging!!, 0.0)
        assertNull(mahPerPercent(emptyList(), null).discharging)
    }

    @Test fun `counter delta is positive in the direction of the session`() {
        val high = CounterPoint(97.0, 6_300_000)
        val low = CounterPoint(20.0, 1_296_000)
        assertEquals(CounterDelta(5004.0, 5004.0 / 77), counterDelta(high, low, charging = false))
        assertEquals(CounterDelta(5004.0, 5004.0 / 77), counterDelta(low, high, charging = true))
        assertEquals(-5004.0, counterDelta(high, low, charging = true).mah, 0.0)
    }

    @Test fun `counter per percent needs 3 points of SoC`() {
        assertNull(counterDelta(CounterPoint(50.0, 3_000_000), CounterPoint(52.0, 3_130_000), true).mahPerPercent)
        assertEquals(65.0, counterDelta(CounterPoint(50.0, 3_000_000), CounterPoint(53.0, 3_195_000), true).mahPerPercent!!, 1e-9)
    }

    @Test fun `design values must be positive`() {
        listOf({ DesignCapacity(0.0, null) }, { DesignCapacity(-1.0, null) }, { DesignCapacity(7000.0, 0.0) }).forEach {
            assertThrows(IllegalArgumentException::class.java) { it() }
        }
    }

    // --- confidence gate ---

    @Test fun `gate needs both 5 sessions and 3 EFC`() {
        assertTrue(ConfidenceGate(4, 10.0).lowAccuracy)
        assertTrue(ConfidenceGate(5, 2.99).lowAccuracy)
        assertFalse(ConfidenceGate(5, 3.0).lowAccuracy)
        assertEquals(Provenance.ESTIMATED, ConfidenceGate(4, 10.0).provenance)
        assertEquals(Provenance.CALCULATED, ConfidenceGate(5, 3.0).provenance)
    }

    @Test fun `banner says what is still missing`() {
        val tail = "needed (minimum 5 sessions >= 25% SoC and 3.0 EFC)."
        assertEquals("Low accuracy — 3 more qualifying charges $tail", ConfidenceGate(2, 1.0).warning)
        assertEquals("Low accuracy — 1 more qualifying charge $tail", ConfidenceGate(4, 9.0).warning)
        assertEquals("Low accuracy — 0.5 more EFC $tail", ConfidenceGate(6, 2.5).warning)
        assertEquals("Low accuracy — 0.1 more EFC $tail", ConfidenceGate(6, 2.9).warning)
        assertEquals("Low accuracy — 0.1 more EFC $tail", ConfidenceGate(6, 2.99).warning)
        assertNull(ConfidenceGate(5, 3.0).warning)
    }

    @Test fun `EFC counts all charge against design capacity`() {
        assertEquals(3.0, equivalentFullCycles(21_000.0, gt7t), 0.0)
        assertEquals(3.0, equivalentFullCycles(-21_000.0, gt7t), 0.0)
    }

    // --- trend ---

    @Test fun `trend is frozen until the gate opens`() {
        val losing = (0..4).map { estimate(7000.0 - 70 * it, time = it * month) }
        assertNull(summarizeHealth(losing, 20_999.0, gt7t).trendPerMonth)
        assertNull(summarizeHealth(losing.take(4), 21_000.0, gt7t).trendPerMonth)
        assertEquals(-1.0, summarizeHealth(losing, 21_000.0, gt7t).trendPerMonth!!, 1e-9)
    }

    @Test fun `trend needs points spread over time`() {
        assertNull(slopePerMonth(emptyList()))
        assertNull(slopePerMonth(points(95.0, 96.0)))
    }

    // --- sanity ratio ---

    private fun session(charging: Boolean, mah: Double, soc: Double) =
        SessionTotals(charging, 1000, 0, mah, 0.0, true, soc, null, null, null, false)

    @Test fun `sanity ratio warns outside its limits`() {
        listOf(0.89 to true, 0.90 to false, 1.0 to false, 1.08 to false, 1.09 to true).forEach { (eta, warns) ->
            assertEquals("eta $eta", warns, SanityRatio(eta).warning)
        }
    }

    @Test fun `sanity ratio equals Qout over Qin for equal SoC swings`() {
        val r = coulombicSanity(listOf(session(true, 4000.0, 60.0), session(false, 3400.0, 60.0)))!!
        assertEquals(0.85, r.eta, 1e-9)
        assertTrue(r.warning)
    }

    @Test fun `unequal SoC swings are not a false alarm`() {
        val r = coulombicSanity(listOf(session(true, 4200.0, 60.0), session(false, 2100.0, 30.0)))!!
        assertEquals(1.0, r.eta, 1e-9)
        assertFalse(r.warning)
    }

    @Test fun `sanity ratio needs 25 percent in both directions and positive charge`() {
        assertNull(coulombicSanity(emptyList()))
        assertNull(coulombicSanity(listOf(session(true, 4000.0, 60.0))))
        assertNull(coulombicSanity(listOf(session(true, 4000.0, 60.0), session(false, 1000.0, 24.0))))
        assertNull(coulombicSanity(listOf(session(true, 0.0, 60.0), session(false, 4000.0, 60.0))))
        assertNotNull(coulombicSanity(listOf(session(true, 1700.0, 25.0), session(false, 1700.0, 25.0))))
    }

    @Test fun `trend mean covers the last five accepted sessions and skips outliers`() {
        val design = DesignCapacity(1000.0, null)
        val day = 86_400_000L
        val percents = listOf(100.0, 99.0, 98.0, 97.0, 96.0, 95.0, 50.0)
        // Newest first, as the database returns them.
        val trend = healthTrend(
            percents.mapIndexed { i, p -> CapacityEstimate(i * day, p * 10, null, 1.0) }.reversed(), design,
        )
        assertEquals(percents, trend.map { it.percent })
        assertEquals(100.0, trend[0].mean!!, 1e-9)
        assertEquals(0.0, trend[0].standardError, 0.0)
        assertEquals(99.5, trend[1].mean!!, 1e-9)
        assertEquals(97.0, trend[5].mean!!, 1e-9)
        assertTrue(trend[5].standardError > 0)
        assertNull(trend[6].mean)
        assertTrue(healthTrend(emptyList(), design).isEmpty())
    }
}
