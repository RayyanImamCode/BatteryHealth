package com.batteryhealth.domain.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorProbeTest {
    private fun probe(vararg samples: Pair<ChargeStatus, Double?>) =
        samples.fold(ProbeResult()) { result, (status, ma) -> result.plus(reading(0, status, currentMa = ma)) }

    @Test fun `both directions with the right sign confirm the sensor`() {
        val result = probe(ChargeStatus.CHARGING to 600.0, ChargeStatus.DISCHARGING to -300.0)
        assertTrue(result.confirmed)
        assertFalse(probe(ChargeStatus.CHARGING to 600.0).confirmed)
    }

    @Test fun `missing and near-zero current and other states prove nothing`() {
        val result = probe(
            ChargeStatus.CHARGING to null, ChargeStatus.DISCHARGING to -49.0, ChargeStatus.FULL to 600.0,
        )
        assertEquals(ProbeResult(), result)
        assertFalse(result.signSuspicious)
    }

    @Test fun `mostly wrong signs are reported but one late sample is not`() {
        assertTrue(probe(ChargeStatus.CHARGING to -600.0, ChargeStatus.DISCHARGING to 300.0).signSuspicious)
        assertTrue(
            probe(ChargeStatus.CHARGING to 600.0, ChargeStatus.DISCHARGING to 600.0, ChargeStatus.DISCHARGING to -300.0).confirmed,
        )
    }
}
