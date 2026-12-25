package com.batteryhealth.domain.health

import com.batteryhealth.domain.health.ChargeStatus.CHARGING
import com.batteryhealth.domain.health.ChargeStatus.DISCHARGING
import com.batteryhealth.domain.health.ChargeStatus.FULL
import com.batteryhealth.domain.health.ChargeStatus.NOT_CHARGING
import com.batteryhealth.domain.health.ChargeStatus.UNKNOWN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTrackerTest {
    private val tracker = SessionTracker()
    private val design = DesignCapacity(7000.0, 26.24)

    private fun NormalizedReading.screen(on: Boolean) = copy(raw = raw.copy(screenOn = on))

    @Test fun `a direction change ends the session and starts the next`() {
        assertNull(tracker.add(reading(0, soc = 50.0)))
        assertNull(tracker.add(reading(10_000, soc = 51.0)))
        val ended = tracker.add(reading(15_000, DISCHARGING, soc = 51.0, currentMa = -300.0))!!
        assertTrue(ended.charging)
        assertEquals(0L to 10_000L, ended.startMs to ended.endMs)
        assertEquals(50.0 to 51.0, ended.startSoc to ended.endSoc)
        assertEquals(false, tracker.current!!.charging)
        assertEquals(15_000L, tracker.current!!.startMs)
    }

    @Test fun `FULL pauses and unknown states keep the session`() {
        tracker.add(reading(0))
        listOf(FULL, NOT_CHARGING, UNKNOWN, CHARGING).forEachIndexed { i, status ->
            assertNull(tracker.add(reading((i + 1) * 1000L, status)))
        }
        assertEquals(0L, tracker.current!!.startMs)
        assertEquals(4_000L, tracker.current!!.endMs)
    }

    @Test fun `no session starts without a direction or SoC`() {
        listOf(reading(0, NOT_CHARGING), reading(0, UNKNOWN), reading(0, soc = null)).forEach {
            tracker.add(it)
            assertNull(tracker.current)
        }
    }

    @Test fun `screen time follows the state before each step and end SoC skips unknown values`() {
        tracker.add(reading(0, soc = 50.0).screen(true))
        tracker.add(reading(10_000, soc = 51.0).screen(false))
        tracker.add(reading(40_000, soc = null).screen(true))
        val s = tracker.current!!
        assertEquals(10_000L to 30_000L, s.screenOn.elapsedMs to s.screenOff.elapsedMs)
        assertEquals(51.0, s.endSoc, 0.0)
    }

    @Test fun `finish returns the session once`() {
        tracker.add(reading(0))
        assertNotNull(tracker.finish())
        assertNull(tracker.finish())
    }

    // --- rate and time left ---

    private fun snapshot(charging: Boolean, from: Double, to: Double, hours: Double, mah: Double, gapHours: Double = 0.0) =
        SessionSnapshot(
            0, 0, from, to,
            SessionTotals(
                charging, (hours * 3_600_000).toLong(), (gapHours * 3_600_000).toLong(), mah, 0.0, true, 0.0,
                null, null, null, false,
            ),
            WearStats(), ScreenUse(), ScreenUse(),
        )

    @Test fun `rate uses SoC once it moved 3 points and current before that`() {
        assertEquals(1.5, percentPerHour(snapshot(false, 80.0, 77.0, 2.0, 700.0), design)!!, 1e-9)
        // 140 mAh in 1 measured hour is 2% of 7000 mAh; the unmeasured hour does not dilute it.
        assertEquals(2.0, percentPerHour(snapshot(false, 80.0, 78.0, 2.0, 140.0, gapHours = 1.0), design)!!, 1e-9)
    }

    @Test fun `rate is negative when a charger loses ground and null without data`() {
        assertEquals(-5.0, percentPerHour(snapshot(true, 50.0, 45.0, 1.0, -350.0), design)!!, 1e-9)
        assertNull(percentPerHour(snapshot(true, 50.0, 50.0, 0.0, 0.0), design))
        assertNull(percentPerHour(snapshot(true, 50.0, 51.0, 1.0, 70.0), null))
    }

    @Test fun `current based rate needs one measured minute`() {
        val minute = 1 / 60.0
        assertNull(percentPerHour(snapshot(true, 50.0, 50.0, 2 * minute, 10.0, gapHours = 1.1 * minute), design))
        assertEquals(10.0, percentPerHour(snapshot(true, 50.0, 50.0, minute, 700.0 / 60), design)!!, 1e-9)
    }

    @Test fun `time left goes to full or empty`() {
        assertEquals(4 * 3_600_000L, timeLeftMs(80.0, true, 5.0))
        assertEquals(16 * 3_600_000L, timeLeftMs(80.0, false, 5.0))
    }

    @Test fun `time left is unknown for a useless rate`() {
        assertNull(timeLeftMs(80.0, false, null))
        assertNull(timeLeftMs(80.0, true, 0.0))
        assertNull(timeLeftMs(80.0, true, -1.0))
        assertNull(timeLeftMs(100.0, true, 5.0))
        assertEquals(160 * 3_600_000L, timeLeftMs(80.0, false, 0.5))
        assertNull(timeLeftMs(80.0, false, 0.2))
    }

    // --- rates per screen state ---

    private val hour = 3_600_000L

    @Test fun `current rates split by screen state and need a measured minute`() {
        val session = snapshot(false, 80.0, 79.0, 2.0, 210.0).copy(
            screenOn = ScreenUse(hour, hour, 175.0),
            // Half the time was a gap; the rate uses the measured half only.
            screenOff = ScreenUse(hour, hour / 2, 35.0),
        )
        val rates = currentRates(session, design)
        assertEquals(2.5, rates.screenOn!!, 1e-9)
        assertEquals(1.0, rates.screenOff!!, 1e-9)
        assertNull(currentRates(session.copy(screenOff = ScreenUse(hour, 59_999, 35.0)), design).screenOff)
        assertNull(currentRates(session, null).screenOn)
    }

    @Test fun `history weights long sessions more and fills only what is missing`() {
        val history = historicalRates(
            listOf(
                PastSession(10.0, hour, ScreenUse(hour, hour, 700.0), ScreenUse()),
                PastSession(10.0, 3 * hour, ScreenUse(), ScreenUse(3 * hour, 3 * hour, 210.0)),
            ),
            design,
        )
        assertEquals(5.0, history.combined!!, 1e-9)
        assertEquals(10.0, history.screenOn!!, 1e-9)
        assertEquals(1.0, history.screenOff!!, 1e-9)
        assertEquals(Rates(7.0, history.screenOff, 5.0), Rates(screenOn = 7.0).orElse(history))
        assertEquals(Rates(), historicalRates(emptyList(), design))
        assertNull(historicalRates(listOf(PastSession(2.9, hour, ScreenUse(), ScreenUse())), design).combined)
    }
}
