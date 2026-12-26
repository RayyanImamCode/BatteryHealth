package com.batteryhealth.data

import com.batteryhealth.data.db.BatterySampleEntity
import com.batteryhealth.data.db.SessionType
import com.batteryhealth.domain.health.ChargeStatus
import com.batteryhealth.domain.health.CurrentPolarity
import com.batteryhealth.domain.health.CurrentScale
import com.batteryhealth.domain.health.DesignCapacity
import com.batteryhealth.domain.health.MahPerPercent
import com.batteryhealth.domain.health.RawBatteryReading
import com.batteryhealth.domain.health.SensorNormalizer
import com.batteryhealth.domain.health.SensorSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryMonitorTest {
    private var next: RawBatteryReading? = null
    private val samples = FakeSampleDao()
    private val sessions = FakeSessionDao()
    private val resistances = FakeResistanceDao()
    private val design = DesignCapacity(7000.0, 26.81)

    private fun monitor(model: String = "RMX5085", store: SensorSettingsStore = store(model)) = BatteryMonitor(
        dataSource = object : BatteryDataSource {
            override fun read() = next
        },
        normalizer = SensorNormalizer(),
        settingsStore = store,
        sampleDao = samples,
        sessionDao = sessions,
        resistanceDao = resistances,
        health = MutableStateFlow(null),
        mahPerPercent = MutableStateFlow(MahPerPercent(70.0, 70.0)),
    )

    private fun store(model: String) = SensorSettingsStore(InMemoryDataStore(), SensorSettings.defaultFor(model))

    private suspend fun BatteryMonitor.at(
        seconds: Int, status: ChargeStatus, level: Int = 50, current: Int = -1000, sysfs: Int? = 4000,
    ) {
        next = RawBatteryReading(
            timestampMs = seconds * 1000L, level = level, scale = 100, status = status, rawVoltage = 4,
            preciseVoltage = sysfs, rawCurrent = current, temperatureDeciC = 280, chargeCounterUah = null,
            cycleCount = 22, plugType = 0, screenOn = true,
        )
        record()
    }

    @Test fun `a running session is saved each minute in one row and closed on unplug`() = runTest {
        val monitor = monitor()
        for (s in 0..55 step 5) monitor.at(s, ChargeStatus.CHARGING)
        assertTrue(sessions.rows.value.isEmpty())
        for (s in 60..130 step 5) monitor.at(s, ChargeStatus.CHARGING, level = 51)
        assertEquals(1, sessions.rows.value.size)
        assertEquals(120_000L, sessions.rows.value.single().endTimestamp)

        monitor.at(135, ChargeStatus.DISCHARGING, current = 400)
        val saved = sessions.rows.value.single()
        assertEquals(SessionType.CHARGE, saved.type)
        assertEquals(130_000L, saved.endTimestamp)
        assertEquals(51.0, saved.endSoc, 0.0)
        assertEquals(2 * 1000 * 130 / 3600.0, saved.integratedMah, 1e-6)
        assertEquals(28, samples.rows.size)
        assertEquals(false, monitor.live.value!!.charging)
    }

    @Test fun `the next session gets its own row`() = runTest {
        val monitor = monitor()
        for (s in 0..90 step 15) monitor.at(s, ChargeStatus.CHARGING)
        for (s in 100..190 step 15) monitor.at(s, ChargeStatus.DISCHARGING, current = 400)
        monitor.finish()
        assertEquals(listOf(SessionType.CHARGE, SessionType.DISCHARGE), sessions.rows.value.map { it.type })
        assertNull(monitor.live.value)
    }

    @Test fun `sessions under a minute are not stored`() = runTest {
        val monitor = monitor()
        monitor.at(0, ChargeStatus.CHARGING)
        monitor.at(30, ChargeStatus.CHARGING)
        monitor.finish()
        assertTrue(sessions.rows.value.isEmpty())
    }

    @Test fun `a qualifying charge reaches the health summary`() = runTest {
        val monitor = monitor()
        // 30 minutes at 2 x 3500 mA adds 3500 mAh over 50 points of SoC.
        for (s in 0..1800 step 5) monitor.at(s, ChargeStatus.CHARGING, level = 20 + s * 50 / 1800, current = -3500)
        monitor.finish()
        val row = sessions.rows.value.single()
        assertTrue(row.qualifyingForHealth)
        val health = summarize(sessions.rows.value, design)
        assertEquals(100.0, health.sohCharge!!.percent, 0.1)
        assertEquals(0.5, health.gate.efc, 1e-6)
    }

    @Test fun `current steps store internal resistance`() = runTest {
        val monitor = monitor()
        monitor.at(0, ChargeStatus.CHARGING, current = -1000, sysfs = 3990)
        monitor.at(5, ChargeStatus.CHARGING, current = -1000, sysfs = 4000)
        monitor.at(10, ChargeStatus.CHARGING, current = -2000, sysfs = 4060)
        assertEquals(60.0, resistances.rows.value.single().rIntMohm, 1e-9)
    }

    @Test fun `a stale voltage stores no resistance`() = runTest {
        val monitor = monitor()
        for (s in 0..60 step 5) monitor.at(s, ChargeStatus.CHARGING, current = -1000, sysfs = 4000)
        monitor.at(65, ChargeStatus.CHARGING, current = -2000, sysfs = 4060)
        assertTrue(resistances.rows.value.isEmpty())
    }

    @Test fun `only a whole volt fallback is stored as truncated`() = runTest {
        val monitor = monitor()
        monitor.at(0, ChargeStatus.CHARGING, sysfs = 4000)
        monitor.at(5, ChargeStatus.CHARGING, sysfs = null)
        assertEquals(listOf(4000.0 to false, 4000.0 to true), samples.rows.map { it.normalizedVoltageMv to it.isTruncatedVoltage })
    }

    @Test fun `learned calibration is persisted`() = runTest {
        val store = store("Pixel 99")
        val monitor = monitor(store = store)
        for (s in 0..14) monitor.at(s, ChargeStatus.CHARGING, current = -700)
        val settings = store.settings.first()
        assertEquals(CurrentScale.MILLIAMPS, settings.calibratedScale)
        assertEquals(CurrentPolarity.NEGATIVE_CHARGING, settings.calibratedPolarity)
    }

    @Test fun `peek and a missing battery store nothing`() = runTest {
        val monitor = monitor()
        assertNull(monitor.record())
        monitor.at(0, ChargeStatus.CHARGING)
        assertNotNull(monitor.peek())
        assertEquals(1, samples.rows.size)
    }

    @Test fun `changing the cell setting starts a new session and saves the old one`() = runTest {
        val monitor = monitor()
        for (s in 0..90 step 5) monitor.at(s, ChargeStatus.CHARGING)
        val first = monitor.runningSessionId.value
        assertEquals(1L, first)
        monitor.changeSettings { it.copy(isDualCell = true) }
        assertEquals("no change keeps the session", first, monitor.runningSessionId.value)

        monitor.changeSettings { it.copy(isDualCell = false) }
        assertEquals(0L, monitor.runningSessionId.value)
        for (s in 95..185 step 5) monitor.at(s, ChargeStatus.CHARGING)
        monitor.finish()
        val (dual, single) = sessions.rows.value
        assertEquals(2 * 1000 * 90 / 3600.0, dual.integratedMah, 1e-6)
        assertEquals(1000 * 90 / 3600.0, single.integratedMah, 1e-6)
    }

    @Test fun `status shows the running session and screen use is stored`() = runTest {
        val monitor = monitor()
        for (s in 0..60 step 5) monitor.at(s, ChargeStatus.DISCHARGING, current = 600)
        assertEquals(false, monitor.status()!!.session!!.charging)
        monitor.finish()
        val row = sessions.rows.value.single()
        assertEquals(60_000L, row.screenOnMs)
        assertEquals(20.0, row.screenOnMah, 1e-6)
        assertEquals(0L, row.screenOffMs)
    }

    @Test fun `CSV has one column per header and leaves unknown values empty`() {
        val line = BatterySampleEntity(
            7, 1000, 61.0, ChargeStatus.CHARGING, 4, null, -502, 502.0, null, 27.6, true, null, 2, true,
        ).toCsvLine()
        assertEquals("1000,61.0,CHARGING,4,,-502,502.0,,27.6,true,,2,true", line)
        assertEquals(SAMPLE_CSV_HEADER.split(',').size, line.split(',').size)
    }
}
