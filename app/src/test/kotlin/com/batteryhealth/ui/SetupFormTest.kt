package com.batteryhealth.ui

import com.batteryhealth.domain.health.DesignCapacity
import com.batteryhealth.ui.components.niceStep
import com.batteryhealth.ui.setup.SetupForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupFormTest {
    @Test fun `valid input gives a design capacity`() {
        assertEquals(DesignCapacity(7000.0, 26.24), SetupForm("7000", "26,24", true).design)
        assertEquals(DesignCapacity(5000.0, null), SetupForm(" 5000 ", "", false).design)
        assertTrue(SetupForm("7000", "", true).complete)
    }

    @Test fun `bad numbers are refused`() {
        listOf("", "abc", "0", "-7000", "499", "30001", "NaN", "Infinity").forEach {
            assertNotNull(it, SetupForm(it).mahError)
            assertNull(it, SetupForm(it, "", true).design)
        }
        assertNotNull(SetupForm("7000", "x").whError)
        assertNotNull(SetupForm("7000", "262.4").whError)
        assertNull(SetupForm("7000", "262.4", true).design)
    }

    @Test fun `the cell question must be answered`() {
        assertFalse(SetupForm("7000", "", null).complete)
    }

    @Test fun `chart steps give at most five labels`() {
        assertEquals(1.0, niceStep(0.0, 1.0), 0.0)
        assertEquals(1.0, niceStep(5.0, 1.0), 0.0)
        assertEquals(20.0, niceStep(80.0, 1.0), 0.0)
        listOf(6.0, 37.0, 100.0, 400.0, 9_999.0).forEach { assertTrue(it / niceStep(it, 1.0) in 1.0..5.0) }
    }
}
