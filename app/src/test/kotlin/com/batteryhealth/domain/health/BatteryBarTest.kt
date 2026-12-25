package com.batteryhealth.domain.health

import org.junit.Assert.assertEquals
import org.junit.Test

class BatteryBarTest {
    @Test fun `colour bands switch just above 20 and 50`() {
        assertEquals(BatteryBand.RED, batteryBand(0.0))
        assertEquals(BatteryBand.RED, batteryBand(20.0))
        assertEquals(BatteryBand.AMBER, batteryBand(21.0))
        assertEquals(BatteryBand.AMBER, batteryBand(50.0))
        assertEquals(BatteryBand.GREEN, batteryBand(51.0))
    }

    @Test fun `segments fill from the left and the last one partly`() {
        val fills = (0 until 10).map { segmentFill(76.0, it, 10) }
        assertEquals(List(7) { 1f }, fills.take(7))
        assertEquals(0.6f, fills[7], 1e-5f)
        assertEquals(listOf(0f, 0f), fills.takeLast(2))
        assertEquals(10f, (0 until 10).map { segmentFill(100.0, it, 10) }.sum(), 0f)
        assertEquals(0f, (0 until 10).map { segmentFill(0.0, it, 10) }.sum(), 0f)
    }
}
