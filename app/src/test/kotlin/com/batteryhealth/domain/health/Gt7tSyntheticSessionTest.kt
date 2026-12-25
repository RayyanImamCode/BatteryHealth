package com.batteryhealth.domain.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** End to end: raw GT 7T sensor values in, SoH out. The simulated battery really holds [WORN] mAh. */
class Gt7tSyntheticSessionTest {
    private val design = DesignCapacity(7000.0, 26.24)
    private val gt7t = SensorSettings.defaultFor("RMX5085")

    private fun soh(vararg sessions: SessionTotals) = summarizeHealth(
        sessions.mapIndexedNotNull { i, s -> s.capacityEstimate(i * DAY_MS) },
        sessions.filter { it.charging }.sumOf { it.chargeMah },
        design,
    )

    @Test fun `USB charge recovers the true capacity and energy`() {
        val s = simulateGt7t(WORN, 20.0, 80.0)
        assertEquals(60.0, s.coveredSoc, 0.0)
        assertEquals(0.60 * WORN, s.chargeMah, 5.0)
        val meanVolts = (simulatedMillivolts(20.0) + simulatedMillivolts(80.0)) / 2000.0
        assertEquals(0.60 * WORN / 1000 * meanVolts, s.energyWh, 0.03)
        assertEquals(95.0, soh(s).sohCharge!!.percent, 0.2)
    }

    @Test fun `whole percent SoC shifts one session by at most one step`() {
        // Ends just below 80%, so the phone still shows 79: 60 points of charge over 59 points of SoC.
        val s = simulateGt7t(WORN, 20.0, 79.9)
        assertEquals(59.0, s.coveredSoc, 0.0)
        assertEquals(95.0 * 59.9 / 59, soh(s).sohCharge!!.percent, 0.2)
    }

    @Test fun `120 W class charge above 5000 mA is not read as microamps`() {
        val s = simulateGt7t(WORN, 20.0, 80.0, packMa = 12_000, stepMs = 2_000)
        assertEquals(95.0, soh(s).sohCharge!!.percent, 1.0)
        assertTrue(s.peakW!! > 90)
    }

    @Test fun `without sysfs charge SoH still works and energy SoH is withheld`() {
        val s = simulateGt7t(WORN, 20.0, 80.0, sysfsReadable = false)
        val health = soh(s)
        assertEquals(95.0, health.sohCharge!!.percent, 0.2)
        assertFalse(s.energyReliable)
        assertNull(health.sohEnergy)
    }

    @Test fun `wrong dual cell setting halves the result`() {
        val s = simulateGt7t(WORN, 20.0, 80.0, settings = gt7t.copy(isDualCell = false))
        assertEquals(47.5, soh(s).sohCharge!!.percent, 0.2)
    }

    @Test fun `a dropout lowers the weight but not the capacity`() {
        val clean = simulateGt7t(WORN, 20.0, 80.0).capacityEstimate(0)!!
        val s = simulateGt7t(WORN, 20.0, 80.0, keepSample = { it !in 400..700 })
        assertEquals(0.21, s.gapRatio, 0.01)
        val estimate = s.capacityEstimate(0)!!
        assertEquals(WORN, estimate.capacityMah, 0.03 * WORN)
        assertTrue(estimate.weight < clean.weight)
    }

    @Test fun `micro top ups add EFC but no health session`() {
        val health = soh(simulateGt7t(WORN, 40.0, 60.0))
        assertNull(health.sohCharge)
        assertEquals(0.19, health.gate.efc, 0.005)
        assertEquals(5, health.gate.missingSessions)
    }

    @Test fun `six charges open the gate and a corrupted one is rejected`() {
        val good = listOf(20.0 to 80.0, 10.0 to 85.0, 25.0 to 90.0, 15.0 to 80.0, 30.0 to 95.0)
            .map { (from, to) -> simulateGt7t(WORN, from, to) }
        val corrupted = simulateGt7t(WORN, 20.0, 80.0).let { it.copy(chargeMah = it.chargeMah / 2) }

        val early = soh(*good.take(3).toTypedArray())
        assertEquals(Provenance.ESTIMATED, early.gate.provenance)
        assertNull(early.trendPerMonth)

        val full = soh(*(good + corrupted).toTypedArray())
        assertEquals(Provenance.CALCULATED, full.gate.provenance)
        assertEquals(95.0, full.sohCharge!!.percent, 0.3)
        assertEquals(1, full.sohCharge.sessionsRejected)
        assertTrue(full.sohCharge.standardError!! < 0.5)
        assertNotNull(full.sohEnergy)
        assertNotNull(full.trendPerMonth)
    }

    @Test fun `charge and discharge agree`() {
        val sessions = listOf(
            simulateGt7t(WORN, 20.0, 80.0),
            simulateGt7t(WORN, 80.0, 45.0, packMa = 300, stepMs = 15_000),
        )
        val ratio = coulombicSanity(sessions)!!
        // One SoC step of rounding over 35 points is 3%.
        assertEquals(1.0, ratio.eta, 0.04)
        assertFalse(ratio.warning)
    }

    @Test fun `a wrong dual cell setting cancels out of the sanity ratio`() {
        val wrong = gt7t.copy(isDualCell = false)
        val ratio = coulombicSanity(
            listOf(simulateGt7t(WORN, 20.0, 80.0, settings = wrong), simulateGt7t(WORN, 80.0, 20.0, settings = wrong)),
        )!!
        assertFalse(ratio.warning)
    }

    private companion object {
        const val WORN = 6650.0
        const val DAY_MS = 86_400_000L
    }
}
