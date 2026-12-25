package com.batteryhealth.domain.health

import com.batteryhealth.domain.health.ChargeStatus.CHARGING
import com.batteryhealth.domain.health.ChargeStatus.DISCHARGING
import com.batteryhealth.domain.health.CurrentPolarity.NEGATIVE_CHARGING
import com.batteryhealth.domain.health.CurrentPolarity.POSITIVE_CHARGING
import com.batteryhealth.domain.health.CurrentScale.MICROAMPS
import com.batteryhealth.domain.health.CurrentScale.MILLIAMPS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorNormalizerTest {
    private val gt7t = SensorSettings.defaultFor("RMX5085")
    private val unknown = SensorSettings.defaultFor("Pixel 99")
    private val normalizer = SensorNormalizer()

    private fun raw(
        current: Int? = -707,
        status: ChargeStatus = CHARGING,
        voltage: Int? = 3753,
        sysfs: Int? = null,
        level: Int? = 23,
        scale: Int? = 100,
        temp: Int? = 276,
    ) = RawBatteryReading(
        timestampMs = 0, level = level, scale = scale, status = status, rawVoltage = voltage, preciseVoltage = sysfs,
        rawCurrent = current, temperatureDeciC = temp, chargeCounterUah = 1_352_000, cycleCount = 22,
        plugType = 2, screenOn = true,
    )

    private fun feed(count: Int, settings: SensorSettings, reading: RawBatteryReading): NormalizedReading =
        (1..count).map { normalizer.normalize(reading, settings) }.last()

    // --- GT 7T capture ---

    @Test fun `GT 7T charging sample becomes positive mA and doubled pack power`() {
        val r = normalizer.normalize(raw(current = -707, voltage = 3753), gt7t)
        assertEquals(707.0, r.currentMa!!, 0.0)
        assertEquals(2.0, r.packMultiplier!!, 0.0)
        assertEquals(5.306742, r.powerW!!, 1e-9)
        assertEquals(23.0, r.socPercent!!, 0.0)
        assertEquals(27.6, r.tempC!!, 1e-9)
    }

    @Test fun `GT 7T discharging sample becomes negative current and power`() {
        val r = normalizer.normalize(raw(current = 400, status = DISCHARGING, voltage = 4000), gt7t)
        assertEquals(-400.0, r.currentMa!!, 0.0)
        assertEquals(-3.2, r.powerW!!, 1e-9)
    }

    @Test fun `GT 7T fast charge above 5000 mA stays mA`() {
        val r = feed(20, gt7t, raw(current = -12_000))
        assertEquals(12_000.0, r.currentMa!!, 0.0)
        assertNull(r.learnedScale)
    }

    // --- voltage ---

    @Test fun `truncated volts without sysfs are flagged low precision`() {
        assertEquals(
            VoltageReading(3000.0, VoltageScope.SINGLE_CELL, VoltageFlag.VOLTAGE_TRUNCATED_BUG, lowPrecision = true),
            normalizeVoltage(3),
        )
    }

    @Test fun `truncated volts use sysfs but keep the flag`() {
        assertEquals(
            VoltageReading(4048.0, VoltageScope.SINGLE_CELL, VoltageFlag.VOLTAGE_TRUNCATED_BUG),
            normalizeVoltage(4, precise = 4048),
        )
        assertEquals(4048.0, normalizeVoltage(4, precise = 4_048_000).millivolts!!, 0.0)
    }

    @Test fun `unusable sysfs value falls back to truncated volts`() {
        listOf(0, -1, 4, 5200).forEach {
            val r = normalizeVoltage(3, precise = it)
            assertEquals(3000.0, r.millivolts!!, 0.0)
            assertTrue(r.lowPrecision)
        }
    }

    @Test fun `truncated pack volts are pack scope and implausible ones unusable`() {
        assertEquals(VoltageScope.PACK, normalizeVoltage(7).scope)
        listOf(1, 99).forEach {
            val r = normalizeVoltage(it)
            assertNull(r.millivolts)
            assertNull(r.scope)
            assertEquals(VoltageFlag.VOLTAGE_TRUNCATED_BUG, r.flag)
        }
    }

    @Test fun `voltage range boundaries`() {
        listOf(2500, 3753, 5000).forEach { assertEquals(VoltageScope.SINGLE_CELL, normalizeVoltage(it).scope) }
        listOf(5500, 7660, 10_000).forEach { assertEquals(VoltageScope.PACK, normalizeVoltage(it).scope) }
        listOf(100, 2499, 5001, 5499, 10_001, 100_000, 100_001).forEach {
            assertEquals(VoltageReading(null, null, VoltageFlag.OUT_OF_RANGE), normalizeVoltage(it))
        }
    }

    @Test fun `microvolts are converted`() {
        assertEquals(VoltageReading(3753.0, VoltageScope.SINGLE_CELL, VoltageFlag.OK), normalizeVoltage(3_753_000))
        assertEquals(VoltageScope.PACK, normalizeVoltage(7_660_000).scope)
    }

    @Test fun `absent zero and negative voltage are missing`() {
        listOf(null, 0, -1).forEach { assertEquals(VoltageFlag.MISSING, normalizeVoltage(it).flag) }
    }

    // --- pack multiplier ---

    @Test fun `pack level voltage is never doubled`() {
        val r = normalizer.normalize(raw(current = -1000, voltage = 7660), gt7t)
        assertEquals(1.0, r.packMultiplier!!, 0.0)
        assertEquals(7.66, r.powerW!!, 1e-9)
    }

    @Test fun `already scaled topology and single cell packs are never doubled`() {
        val scaled = gt7t.copy(topology = PackTopology.ALREADY_SCALED)
        assertEquals(1.0, normalizer.normalize(raw(), scaled).packMultiplier!!, 0.0)
        assertEquals(1.0, normalizer.normalize(raw(), gt7t.copy(isDualCell = false)).packMultiplier!!, 0.0)
    }

    @Test fun `unusable voltage gives no power and no dual cell multiplier`() {
        val dual = normalizer.normalize(raw(voltage = null), gt7t)
        assertNull(dual.powerW)
        assertNull(dual.packMultiplier)
        val single = normalizer.normalize(raw(voltage = null), gt7t.copy(isDualCell = false))
        assertNull(single.powerW)
        assertEquals(1.0, single.packMultiplier!!, 0.0)
    }

    // --- scale detection ---

    @Test fun `scale guess switches at 5000`() {
        assertEquals(MILLIAMPS, SensorNormalizer().normalize(raw(current = 4999), unknown).scale)
        assertEquals(MICROAMPS, SensorNormalizer().normalize(raw(current = 5000), unknown).scale)
    }

    @Test fun `scale uses the median so one spike does not flip it`() {
        feed(5, unknown, raw(current = 800))
        assertEquals(MILLIAMPS, normalizer.normalize(raw(current = 900_000), unknown).scale)
    }

    @Test fun `contract device is learned as microamps with positive charging`() {
        val early = feed(14, unknown, raw(current = 1_500_000))
        assertEquals(1500.0, early.currentMa!!, 0.0)
        assertNull(early.learnedScale)
        val r = feed(1, unknown, raw(current = 1_500_000))
        assertEquals(MICROAMPS, r.learnedScale)
        assertEquals(POSITIVE_CHARGING, r.learnedPolarity)
    }

    @Test fun `milliamp device is learned once the window is full`() {
        val r = feed(15, unknown, raw(current = -661))
        assertEquals(MILLIAMPS, r.learnedScale)
        assertEquals(NEGATIVE_CHARGING, r.learnedPolarity)
        assertEquals(661.0, r.currentMa!!, 0.0)
    }

    @Test fun `ambiguous magnitude is never learned`() {
        val r = feed(30, unknown, raw(current = 12_000))
        assertEquals(MICROAMPS, r.scale)
        assertNull(r.learnedScale)
    }

    @Test fun `idle microamp device keeps its stored scale`() {
        val r = feed(15, unknown.copy(calibratedScale = MICROAMPS), raw(current = -3000, status = DISCHARGING))
        assertEquals(-3.0, r.currentMa!!, 0.0)
        assertNull(r.learnedScale)
    }

    @Test fun `impossible milliamps replace a stored milliamp scale`() {
        val r = feed(15, gt7t, raw(current = -700_000))
        assertEquals(MICROAMPS, r.learnedScale)
        assertEquals(700.0, r.currentMa!!, 0.0)
    }

    @Test fun `tiny currents and idle states are not evidence`() {
        feed(20, unknown, raw(current = -49))
        val r = feed(20, unknown, raw(current = -700, status = ChargeStatus.FULL))
        assertNull(r.learnedScale)
        assertNull(r.learnedPolarity)
        assertEquals(POSITIVE_CHARGING, r.polarity)
    }

    // --- polarity detection ---

    @Test fun `negative charging current is inverted from the first sample`() {
        assertEquals(661.0, normalizer.normalize(raw(current = -661), unknown).currentMa!!, 0.0)
    }

    @Test fun `positive discharging current is inverted`() {
        assertEquals(-300.0, normalizer.normalize(raw(current = 300, status = DISCHARGING), unknown).currentMa!!, 0.0)
    }

    @Test fun `discharge evidence outranks a weak charger`() {
        feed(3, unknown, raw(current = -300, status = DISCHARGING))
        val r = feed(10, unknown, raw(current = -200, status = CHARGING))
        assertEquals(POSITIVE_CHARGING, r.polarity)
        assertEquals(-200.0, r.currentMa!!, 0.0)
    }

    @Test fun `weak charger cannot replace stored polarity but discharge can`() {
        val stored = unknown.copy(calibratedScale = MILLIAMPS, calibratedPolarity = POSITIVE_CHARGING)
        assertNull(feed(15, stored, raw(current = -200, status = CHARGING)).learnedPolarity)
        val r = feed(15, stored, raw(current = 300, status = DISCHARGING))
        assertEquals(NEGATIVE_CHARGING, r.learnedPolarity)
        assertEquals(-300.0, r.currentMa!!, 0.0)
    }

    @Test fun `stale samples after unplug do not block learning but a mixed window does`() {
        feed(3, unknown, raw(current = -700, status = DISCHARGING))
        assertEquals(NEGATIVE_CHARGING, feed(12, unknown, raw(current = 300, status = DISCHARGING)).learnedPolarity)

        val mixed = SensorNormalizer()
        val last = (1..15).map {
            mixed.normalize(raw(current = if (it % 2 == 0) 300 else -300, status = DISCHARGING), unknown)
        }.last()
        assertNull(last.learnedPolarity)
    }

    // --- overrides and missing data ---

    @Test fun `overrides beat calibration and evidence`() {
        val settings = gt7t.copy(scaleOverride = MICROAMPS, polarityOverride = POSITIVE_CHARGING)
        val r = feed(15, settings, raw(current = -700))
        assertEquals(-0.7, r.currentMa!!, 1e-9)
    }

    @Test fun `missing current never becomes a number`() {
        listOf(null, Int.MIN_VALUE).forEach {
            val r = normalizer.normalize(raw(current = it), gt7t)
            assertNull(r.currentMa)
            assertNull(r.powerW)
        }
    }

    @Test fun `zero current stays plain zero when inverted`() {
        assertEquals("0.0", normalizer.normalize(raw(current = 0), gt7t).currentMa.toString())
    }

    @Test fun `soc uses the scale and rejects bad input`() {
        assertEquals(50.0, normalizer.normalize(raw(level = 100, scale = 200), gt7t).socPercent!!, 0.0)
        listOf(null to 100, 50 to null, -1 to 100, 50 to 0).forEach { (level, scale) ->
            assertNull(normalizer.normalize(raw(level = level, scale = scale), gt7t).socPercent)
        }
        assertNull(normalizer.normalize(raw(temp = null), gt7t).tempC)
    }

    @Test fun `defaults only pre-calibrate the GT 7T`() {
        assertTrue(gt7t.isDualCell)
        assertFalse(unknown.isDualCell)
        assertNull(unknown.calibratedScale)
        assertNull(unknown.calibratedPolarity)
    }

    @Test fun `median handles odd even and empty input`() {
        assertEquals(2.0, median(listOf(3.0, 1.0, 2.0)), 0.0)
        assertEquals(2.5, median(listOf(4.0, 1.0, 2.0, 3.0)), 0.0)
        assertThrows(IllegalArgumentException::class.java) { median(emptyList()) }
    }
}
