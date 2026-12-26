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
    /** mAh per percent of a 7000 mAh battery. */
    private val scale = 70.0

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
        assertEquals(1.5, percentPerHour(snapshot(false, 80.0, 77.0, 2.0, 700.0), scale)!!, 1e-9)
        // 140 mAh in 1 measured hour is 2% of 7000 mAh; the unmeasured hour does not dilute it.
        assertEquals(2.0, percentPerHour(snapshot(false, 80.0, 78.0, 2.0, 140.0, gapHours = 1.0), scale)!!, 1e-9)
    }

    @Test fun `rate is negative when a charger loses ground and null without data`() {
        assertEquals(-5.0, percentPerHour(snapshot(true, 50.0, 45.0, 1.0, -350.0), scale)!!, 1e-9)
        assertNull(percentPerHour(snapshot(true, 50.0, 50.0, 0.0, 0.0), scale))
        assertNull(percentPerHour(snapshot(true, 50.0, 51.0, 1.0, 70.0), null))
    }

    @Test fun `current based rate needs one measured minute`() {
        val minute = 1 / 60.0
        assertNull(percentPerHour(snapshot(true, 50.0, 50.0, 2 * minute, 10.0, gapHours = 1.1 * minute), scale))
        assertEquals(10.0, percentPerHour(snapshot(true, 50.0, 50.0, minute, 700.0 / 60), scale)!!, 1e-9)
    }

    @Test fun `time left goes to full or empty`() {
        assertEquals(16 * 3_600_000L, timeLeftMs(20.0, true, 5.0))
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

    // --- charging slows down above 80% ---

    private fun hoursToFull(soc: Double, rate: Double) = timeLeftMs(soc, true, rate)!! / 3_600_000.0

    @Test fun `a slow charge keeps its speed to the end`() =
        assertEquals(50 / 9.0, hoursToFull(50.0, 9.0), 1e-3)

    @Test fun `a fast charge slows down from 80 percent`() {
        // 60 points at 100 %/h, then the integral of 1 / (100 - 4.5 x) over 20 points.
        val taper = kotlin.math.ln(10.0) / 4.5
        assertEquals(0.6 + taper, hoursToFull(20.0, 100.0), 1e-3)
        assertEquals(taper, hoursToFull(80.0, 100.0), 1e-3)
        assertEquals(60 / 200.0 + taper, hoursToFull(20.0, 200.0), 1e-3)
        assertTrue(hoursToFull(50.0, 30.0) > 50 / 30.0)
    }

    @Test fun `time to full falls as charge and speed rise and does not jump`() {
        val bySoc = (0..99).map { hoursToFull(it.toDouble(), 60.0) }
        assertTrue(bySoc.zipWithNext().all { (a, b) -> a > b })
        val byRate = (5..150).map { hoursToFull(30.0, it.toDouble()) }
        assertTrue(byRate.zipWithNext().all { (slow, fast) -> slow > fast })
        assertEquals(hoursToFull(79.999, 100.0), hoursToFull(80.001, 100.0), 1e-3)
    }

    // --- recent current ---

    private fun feed(from: Int, to: Int, mA: Double, status: ChargeStatus = DISCHARGING, on: Boolean = true) {
        for (s in from..to step 5) tracker.add(reading(s * 1000L, status, currentMa = mA).screen(on))
    }

    @Test fun `recent current needs a minute and uses the same basis as the integrated charge`() {
        feed(0, 55, -350.0)
        assertNull(tracker.current!!.emaMa)
        feed(60, 120, -350.0)
        // 2 x 350 mA pack current; the integrated charge has the same factor.
        assertEquals(700.0, tracker.current!!.emaMa!!, 1e-6)
        assertEquals(700.0 / 30, tracker.current!!.totals.chargeMah, 1e-6)
        assertEquals(10.0, livePercentPerHour(tracker.current!!, scale)!!, 1e-6)
        assertNull(livePercentPerHour(tracker.current!!, null))
    }

    @Test fun `recent current follows a new workload within minutes`() {
        feed(0, 3600, -200.0)
        feed(3605, 4500, -1000.0)
        val ema = tracker.current!!.emaMa!!
        assertTrue("$ema", ema in 1850.0..2000.0)
    }

    @Test fun `screen off samples never change the discharge current but do count while charging`() {
        feed(0, 120, -350.0)
        feed(125, 600, -2000.0, on = false)
        // The step that ends at 125 s still began with the screen on.
        val ema = tracker.current!!.emaMa!!
        assertTrue("$ema", ema < 800.0)
        tracker.finish()
        feed(700, 900, 1500.0, CHARGING, on = false)
        assertEquals(3000.0, tracker.current!!.emaMa!!, 1e-6)
    }

    // --- estimates per screen state ---

    private val hour = 3_600_000L
    private val past = listOf(PastSession(50.0, 10 * hour, ScreenUse(hour, hour, 700.0), ScreenUse(hour, hour, 210.0)))

    @Test fun `discharge uses recent current with the screen on and only measured standby with it off`() {
        val session = snapshot(false, 80.0, 60.0, 2.0, 1200.0).copy(emaMa = 840.0)
        assertEquals(Rates(12.0, 0.8, 10.0), estimateRates(false, session, past, scale, standbyPerHour = 0.8))
        assertNull(estimateRates(false, session, past, scale, standbyPerHour = null).screenOff)
    }

    @Test fun `discharge falls back to past sessions`() {
        assertEquals(Rates(10.0, null, 5.0), estimateRates(false, null, past, scale, null))
        assertEquals(Rates(), estimateRates(false, null, emptyList(), scale, null))
    }

    @Test fun `charging uses the running charge and never standby`() {
        val session = snapshot(true, 20.0, 40.0, 1.0, 1400.0).copy(
            emaMa = 1050.0, screenOn = ScreenUse(hour, hour / 2, 350.0), screenOff = ScreenUse(hour, 59_999, 700.0),
        )
        assertEquals(Rates(10.0, 3.0, 15.0), estimateRates(true, session, past, scale, 0.8))
        assertEquals(20.0, estimateRates(true, session.copy(emaMa = null), past, scale, 0.8).combined!!, 1e-9)
        assertEquals(5.0, estimateRates(true, null, past, scale, 0.8).combined!!, 1e-9)
    }

    @Test fun `history weights long sessions more`() {
        val history = historicalRates(
            listOf(
                PastSession(10.0, hour, ScreenUse(hour, hour, 700.0), ScreenUse()),
                PastSession(10.0, 3 * hour, ScreenUse(), ScreenUse(3 * hour, 3 * hour, 210.0)),
            ),
            scale,
        )
        assertEquals(Rates(10.0, 1.0, 5.0), history)
        assertEquals(Rates(), historicalRates(emptyList(), scale))
        assertNull(historicalRates(listOf(PastSession(2.9, hour, ScreenUse(), ScreenUse())), scale).combined)
    }
}
