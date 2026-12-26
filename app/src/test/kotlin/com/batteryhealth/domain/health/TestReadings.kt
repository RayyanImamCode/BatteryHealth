package com.batteryhealth.domain.health

import kotlin.math.floor

/** A normalized sample with GT 7T defaults, for tests that need exact values. */
fun reading(
    timeMs: Long,
    status: ChargeStatus = ChargeStatus.CHARGING,
    soc: Double? = 50.0,
    currentMa: Double? = 1000.0,
    voltageMv: Double? = 4000.0,
    multiplier: Double? = 2.0,
    tempC: Double? = 25.0,
    lowPrecision: Boolean = false,
    scope: VoltageScope? = VoltageScope.SINGLE_CELL,
    voltageSinceMs: Long? = timeMs,
) = NormalizedReading(
    raw = RawBatteryReading(
        timestampMs = timeMs, level = null, scale = null, status = status, rawVoltage = null, preciseVoltage = null,
        rawCurrent = null, temperatureDeciC = null, chargeCounterUah = null, cycleCount = null, plugType = 0,
        screenOn = true,
    ),
    socPercent = soc,
    voltage = VoltageReading(voltageMv, scope, VoltageFlag.OK, lowPrecision),
    currentMa = currentMa,
    scale = CurrentScale.MILLIAMPS,
    polarity = CurrentPolarity.NEGATIVE_CHARGING,
    packMultiplier = multiplier,
    powerW = if (voltageMv != null && currentMa != null && multiplier != null) {
        multiplier * voltageMv * currentMa / 1e6
    } else {
        null
    },
    tempC = tempC,
    learnedScale = null,
    learnedPolarity = null,
    voltageSinceMs = voltageSinceMs,
)

/**
 * Simulates a GT 7T as the hardware reports it: whole-volt EXTRA_VOLTAGE, mA with inverted sign, whole-percent SoC.
 * The last sample is the first one at or past [toSoc]. Every sample goes through the real SensorNormalizer and SessionIntegrator.
 */
fun simulateGt7t(
    trueCapacityMah: Double,
    fromSoc: Double,
    toSoc: Double,
    /** Pack current without sign. Both cells carry it, so stored charge grows at twice this rate. */
    packMa: Int = 1000,
    settings: SensorSettings = SensorSettings.defaultFor("RMX5085"),
    sysfsReadable: Boolean = true,
    stepMs: Long = 5_000,
    keepSample: (Int) -> Boolean = { true },
): SessionTotals {
    val charging = toSoc > fromSoc
    val sign = if (charging) 1 else -1
    val normalizer = SensorNormalizer()
    val integrator = SessionIntegrator(charging)
    var soc = fromSoc
    var step = 0
    var done = false
    while (!done) {
        done = (soc - toSoc) * sign >= 0
        if (keepSample(step)) {
            val millivolts = simulatedMillivolts(soc)
            val raw = RawBatteryReading(
                timestampMs = step * stepMs,
                level = floor(soc + 1e-9).toInt(),
                scale = 100,
                status = if (charging) ChargeStatus.CHARGING else ChargeStatus.DISCHARGING,
                rawVoltage = millivolts / 1000,
                preciseVoltage = millivolts.takeIf { sysfsReadable },
                rawCurrent = -sign * packMa,
                temperatureDeciC = 300,
                chargeCounterUah = null,
                cycleCount = 22,
                plugType = if (charging) 2 else 0,
                screenOn = false,
            )
            integrator.add(normalizer.normalize(raw, settings))
        }
        step++
        soc += sign * 2.0 * packMa * stepMs / 3_600_000.0 / trueCapacityMah * 100
    }
    return integrator.totals()
}

/** Straight line from 3.6 V empty to 4.3 V full. */
fun simulatedMillivolts(soc: Double): Int = (3600 + 7 * soc).toInt()
