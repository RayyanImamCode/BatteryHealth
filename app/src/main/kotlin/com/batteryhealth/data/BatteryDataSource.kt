package com.batteryhealth.data

import com.batteryhealth.domain.health.RawBatteryReading

/** Only entry point for hardware reads. Values are raw; pass them through SensorNormalizer. */
interface BatteryDataSource {
    /** Returns null when the system has no battery state to report. */
    fun read(): RawBatteryReading?
}
