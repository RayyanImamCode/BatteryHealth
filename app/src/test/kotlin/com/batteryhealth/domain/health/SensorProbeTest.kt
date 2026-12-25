package com.batteryhealth.domain.health

import java.time.LocalDate
import java.time.ZoneOffset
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

    @Test fun `resistance is one median per day in date order`() {
        val day = 86_400_000L
        val byDay = dailyMedians(listOf(day to 50.0, 0L to 40.0, 1000L to 60.0, 2000L to 900.0), ZoneOffset.UTC)
        assertEquals(listOf(LocalDate.of(1970, 1, 1) to 60.0, LocalDate.of(1970, 1, 2) to 50.0), byDay)
    }
}
