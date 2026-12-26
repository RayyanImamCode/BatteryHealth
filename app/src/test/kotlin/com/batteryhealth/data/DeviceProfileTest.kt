package com.batteryhealth.data

import com.batteryhealth.data.db.BatterySampleEntity
import com.batteryhealth.data.db.BatterySessionEntity
import com.batteryhealth.data.db.SessionType
import com.batteryhealth.domain.health.ChargeStatus
import com.batteryhealth.domain.health.CounterDelta
import com.batteryhealth.domain.health.DesignCapacity
import com.batteryhealth.domain.health.MahPerPercent
import com.batteryhealth.domain.health.historicalRates
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfileTest {
    private val json = File("src/main/assets/device_battery_specs.json").readText()
    private val specs = BundledDeviceSpecRepository { json }

    @Test fun `the GT 7T has its full spec`() {
        val spec = DeviceSpec("Realme GT 7T", 7000, 6850, 26.81, dualCell = true, ratedWh = 26.24)
        assertEquals(spec, specs.find("RMX5085"))
        assertEquals(DesignCapacity(7000.0, 26.81), spec.design)
    }

    @Test fun `Samsung matches any region and plain names do not match longer ones`() {
        assertEquals("Samsung Galaxy S25 Ultra", specs.find("SM-S938B")!!.name)
        assertEquals("Google Pixel 9", specs.find("pixel 9")!!.name)
        assertEquals("Google Pixel 9 Pro XL", specs.find("Pixel 9 Pro XL")!!.name)
        assertNull(specs.find("Pixel 99"))
    }

    @Test fun `every bundled entry is plausible and reachable`() {
        val entries = JSONArray(json)
        assertTrue(entries.length() >= 15)
        for (i in 0 until entries.length()) {
            val entry = entries.getJSONObject(i)
            val model = entry.optJSONArray("models")?.getString(0) ?: entry.getString("modelPrefix")
            val spec = specs.find(model)!!
            assertEquals(entry.getString("name"), spec.name)
            assertTrue(spec.typicalMah in 3000..8000)
            spec.ratedMah?.let { assertTrue(it < spec.typicalMah) }
            spec.energyWh?.let { assertTrue(it / spec.typicalMah * 1000 in 3.6..4.0) }
        }
    }

    @Test fun `an unreadable list means unknown phone, not a crash`() {
        assertNull(BundledDeviceSpecRepository { "not json" }.find("RMX5085"))
        assertNull(BundledDeviceSpecRepository { throw IOException("gone") }.find("RMX5085"))
    }

    @Test fun `the profile starts with the default and keeps what the user saved`() = runTest {
        val store = BatteryProfileStore(InMemoryDataStore(), DesignCapacity(7000.0, 26.81))
        assertEquals(DesignCapacity(7000.0, 26.81), store.design.first())
        assertFalse(store.setupDone.first())
        store.completeSetup(DesignCapacity(5000.0, 19.0))
        store.completeSetup(DesignCapacity(5100.0, null))
        assertEquals(DesignCapacity(5100.0, null), store.design.first())
        assertTrue(store.setupDone.first())
        assertNull(BatteryProfileStore(InMemoryDataStore(), null).design.first())
    }

    private fun session(type: SessionType, from: Double, to: Double, mah: Double) = BatterySessionEntity(
        type = type, startTimestamp = 0, endTimestamp = 3_600_000, startSoc = from, endSoc = to, integratedMah = mah,
        integratedWh = 0.0, peakW = null, peakTempC = null, avgCurrentMa = null, gapRatio = 0.0,
        coveredSoc = kotlin.math.abs(to - from), qualifyingForHealth = false, healthWeight = null,
        estimatedCapacityMah = null, estimatedEnergyWh = null, chargingAbove35Ms = 0, chargingAbove40Ms = 0, above80SocMs = 0,
    )

    @Test fun `stored sessions give rates per direction and the sanity ratio`() {
        val sessions = listOf(
            session(SessionType.DISCHARGE, 80.0, 50.0, 2100.0),
            session(SessionType.CHARGE, 20.0, 80.0, 4200.0),
        )
        assertEquals(30.0, historicalRates(pastSessions(sessions, SessionType.DISCHARGE), null).combined!!, 1e-9)
        assertEquals(60.0, historicalRates(pastSessions(sessions, SessionType.CHARGE), null).combined!!, 1e-9)
        assertEquals(1.0, sanityOf(sessions)!!.eta, 1e-9)
    }

    @Test fun `mAh per percent comes from stored sessions`() = runTest {
        val dao = FakeSessionDao()
        val repository = HealthRepository(dao, flowOf(DesignCapacity(7000.0, 26.81)))
        assertEquals(MahPerPercent(70.0, 70.0), repository.mahPerPercent.first())
        dao.insert(session(SessionType.DISCHARGE, 80.0, 50.0, 1800.0))
        assertEquals(MahPerPercent(70.0, 60.0), repository.mahPerPercent.first())
    }

    private fun sample(hours: Int, level: Double, screenOn: Boolean = false, counterUah: Int? = null) = BatterySampleEntity(
        timestamp = hours * 3_600_000L, level = level, status = ChargeStatus.DISCHARGING, rawVoltage = null,
        normalizedVoltageMv = null, rawCurrent = null, normalizedCurrentMa = null, powerW = null, tempC = null,
        screenOn = screenOn, chargeCounterUah = counterUah, plugType = 0,
    )

    @Test fun `standby never joins two sessions and skips those whose samples were thinned out`() = runTest {
        val sessions = FakeSessionDao()
        val samples = FakeSampleDao()
        fun discharge(from: Int, to: Int) =
            session(SessionType.DISCHARGE, 80.0, 70.0, 0.0).copy(startTimestamp = from * 3_600_000L, endTimestamp = to * 3_600_000L)
        sessions.insert(discharge(0, 4))
        sessions.insert(discharge(400, 404))
        sessions.insert(discharge(410, 412))
        samples.rows += listOf(
            sample(0, 90.0), sample(4, 50.0), sample(400, 80.0), sample(404, 78.0), sample(410, 70.0), sample(412, 69.0),
        )
        // 3 points over 4 + 2 hours; the first session is more than 13 days old.
        assertEquals(0.5, standbyPerHour(sessions, samples) { 412 * 3_600_000L }.first()!!, 1e-9)
    }

    @Test fun `the counter check uses the outer samples of the session`() = runTest {
        val samples = FakeSampleDao()
        samples.rows += listOf(sample(0, 80.0, counterUah = 5_200_000), sample(1, 60.0, counterUah = 3_900_000), sample(2, 50.0, counterUah = 1))
        val stored = session(SessionType.DISCHARGE, 80.0, 60.0, 1200.0)
        assertEquals(CounterDelta(1300.0, 65.0), counterDelta(samples, stored))
        assertNull(counterDelta(FakeSampleDao(), stored))
    }
}
