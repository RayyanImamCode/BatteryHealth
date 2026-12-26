package com.batteryhealth.domain.health

enum class ChargeStatus { CHARGING, DISCHARGING, NOT_CHARGING, FULL, UNKNOWN }

/** Values exactly as the hardware reported them. Null means the device did not report the field. */
data class RawBatteryReading(
    val timestampMs: Long,
    val level: Int?,
    val scale: Int?,
    val status: ChargeStatus,
    /** EXTRA_VOLTAGE. Contract says mV, but devices also report V or µV. */
    val rawVoltage: Int?,
    /** Second source for the voltage, read only when [rawVoltage] is truncated. */
    val preciseVoltage: Int?,
    /** BATTERY_PROPERTY_CURRENT_NOW. Contract says µA and positive = charging; the GT 7T breaks both. */
    val rawCurrent: Int?,
    val temperatureDeciC: Int?,
    val chargeCounterUah: Int?,
    val cycleCount: Int?,
    val plugType: Int,
    val screenOn: Boolean,
)

enum class CurrentScale(val unitsPerMa: Double) { MILLIAMPS(1.0), MICROAMPS(1000.0) }

/** Sign the hardware uses while charging. */
enum class CurrentPolarity { POSITIVE_CHARGING, NEGATIVE_CHARGING }

/** ALREADY_SCALED: the device already reports whole-pack values, so never apply the dual-cell 2x. */
enum class PackTopology { AUTO, ALREADY_SCALED }

/** Overrides are set by the user and always win. Calibrated values are learned from readings. */
data class SensorSettings(
    val isDualCell: Boolean = false,
    val topology: PackTopology = PackTopology.AUTO,
    val calibratedScale: CurrentScale? = null,
    val calibratedPolarity: CurrentPolarity? = null,
    val scaleOverride: CurrentScale? = null,
    val polarityOverride: CurrentPolarity? = null,
) {
    companion object {
        /**
         * The GT 7T must start calibrated: it can fast-charge above 5000 mA, where magnitude alone looks like µA.
         */
        fun defaultFor(model: String): SensorSettings = when (model) {
            "RMX5085" -> SensorSettings(
                isDualCell = true,
                calibratedScale = CurrentScale.MILLIAMPS,
                calibratedPolarity = CurrentPolarity.NEGATIVE_CHARGING,
            )
            else -> SensorSettings()
        }
    }
}

enum class VoltageFlag { OK, VOLTAGE_TRUNCATED_BUG, MISSING, OUT_OF_RANGE }

enum class VoltageScope { SINGLE_CELL, PACK }

/** [millivolts] and [scope] are null together, when the value is unusable. */
data class VoltageReading(
    val millivolts: Double?,
    val scope: VoltageScope?,
    val flag: VoltageFlag,
    /** True when only whole volts are known, so power and energy can be about 25% low. */
    val lowPrecision: Boolean = false,
)

/** Positive current and power mean charging. */
data class NormalizedReading(
    val raw: RawBatteryReading,
    val socPercent: Double?,
    val voltage: VoltageReading,
    val currentMa: Double?,
    val scale: CurrentScale,
    val polarity: CurrentPolarity,
    /** 1 or 2; applies to both power and integrated charge. Null when a dual-cell voltage is unusable. */
    val packMultiplier: Double?,
    val powerW: Double?,
    val tempC: Double?,
    /** New calibration the caller should persist. Null when there is nothing new. */
    val learnedScale: CurrentScale?,
    val learnedPolarity: CurrentPolarity?,
    /** When the current voltage value was first seen. Null while its age is unknown. */
    val voltageSinceMs: Long? = null,
) {
    /**
     * Current on the same basis as the design capacity ("1S equivalent"): twice the pack current on a dual-cell pack
     * that reports one cell. For charge only. Power is pack voltage times pack current.
     */
    val equivalentCurrentMa: Double? get() = if (currentMa == null || packMultiplier == null) null else currentMa * packMultiplier
}
