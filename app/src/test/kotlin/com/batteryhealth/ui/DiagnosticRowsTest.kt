package com.batteryhealth.ui

import com.batteryhealth.domain.health.ChargeStatus
import com.batteryhealth.domain.health.RawBatteryReading
import com.batteryhealth.domain.health.SensorNormalizer
import com.batteryhealth.domain.health.SensorSettings
import com.batteryhealth.ui.diagnostics.DiagnosticRow
import com.batteryhealth.ui.diagnostics.diagnosticRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticRowsTest {
    private fun rows(voltage: Int?, sysfs: Int? = null, current: Int? = -561, cycles: Int? = 22) = diagnosticRows(
        SensorNormalizer().normalize(
            RawBatteryReading(0, 61, 100, ChargeStatus.CHARGING, voltage, sysfs, current, 276, 3_836_000, cycles, 2, true),
            SensorSettings.defaultFor("RMX5085"),
        ),
    ).associateBy { it.label }

    @Test fun `truncated voltage with a precise source is flagged and explained`() {
        val rows = rows(voltage = 4, sysfs = 4048)
        assertEquals(DiagnosticRow("EXTRA_VOLTAGE", "4", "4048 mV\nVOLTAGE_TRUNCATED_BUG", true), rows["EXTRA_VOLTAGE"])
        assertEquals("Used instead", rows["Precise voltage"]!!.normalized)
        assertEquals(DiagnosticRow("CURRENT_NOW", "-561", "+561 mA pack · 2S\n+1,122 mA (1S\u00A0eq)"), rows["CURRENT_NOW"])
        assertEquals("+4.54 W", rows["Pack power"]!!.normalized)
        assertEquals("mA", rows["Detected scale"]!!.normalized)
        assertEquals("Active", rows["Polarity inversion"]!!.normalized)
        assertEquals("Active (2×)", rows["Dual-cell multiplier"]!!.normalized)
    }

    @Test fun `no precise source is a warning`() {
        assertTrue(rows(voltage = 4)["Precise voltage"]!!.warning)
    }

    @Test fun `missing values never crash and optional rows disappear`() {
        val rows = rows(voltage = null, current = null, cycles = null)
        assertEquals("—\nMISSING", rows["EXTRA_VOLTAGE"]!!.normalized)
        assertEquals("—", rows["CURRENT_NOW"]!!.normalized)
        assertTrue(rows["Dual-cell multiplier"]!!.warning)
        assertTrue("EXTRA_CYCLE_COUNT" !in rows && "Precise voltage" !in rows)
        assertEquals("Off", rows(voltage = 7660)["Dual-cell multiplier"]!!.normalized)
    }
}
