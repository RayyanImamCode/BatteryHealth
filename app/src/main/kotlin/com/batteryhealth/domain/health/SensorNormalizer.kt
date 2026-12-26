package com.batteryhealth.domain.health

import kotlin.math.abs

/**
 * Converts raw readings to mV, mA (positive = charging) and W.
 *
 * Keeps a rolling window of recent currents, so use one instance and call it from one coroutine at a time.
 */
class SensorNormalizer {
    private val magnitudes = ArrayDeque<Double>()

    // true = the sign seen in that state means "negative is charging"
    private val invertedWhileCharging = ArrayDeque<Boolean>()
    private val invertedWhileDischarging = ArrayDeque<Boolean>()

    private var lastReadMs: Long? = null
    private var lastMillivolts: Double? = null
    private var voltageSinceMs: Long? = null

    fun normalize(raw: RawBatteryReading, settings: SensorSettings): NormalizedReading {
        val rawCurrent = raw.rawCurrent?.takeIf { it != Int.MIN_VALUE }
        if (rawCurrent != null) observe(rawCurrent, raw.status)

        val provenScale = provenScale(settings.calibratedScale)
        val scale = settings.scaleOverride
            ?: provenScale
            ?: settings.calibratedScale
            ?: guessScale(rawCurrent)
        val provenPolarity = provenPolarity(settings.calibratedPolarity)
        val polarity = settings.polarityOverride
            ?: provenPolarity
            ?: settings.calibratedPolarity
            ?: guessPolarity()

        val currentMa = rawCurrent?.let {
            val signed = if (polarity == CurrentPolarity.NEGATIVE_CHARGING) -it else it
            signed / scale.unitsPerMa
        }
        val voltage = normalizeVoltage(raw.rawVoltage, raw.preciseVoltage)
        val multiplier = packMultiplier(settings, voltage.scope)
        return NormalizedReading(
            raw = raw,
            socPercent = socPercent(raw.level, raw.scale),
            voltage = voltage,
            currentMa = currentMa,
            scale = scale,
            polarity = polarity,
            packMultiplier = multiplier,
            powerW = if (voltage.millivolts != null && currentMa != null && multiplier != null) {
                multiplier * voltage.millivolts * currentMa / 1_000_000.0
            } else {
                null
            },
            tempC = raw.temperatureDeciC?.let { it / 10.0 },
            learnedScale = provenScale.takeIf { it != settings.calibratedScale },
            learnedPolarity = provenPolarity.takeIf { it != settings.calibratedPolarity },
            voltageSinceMs = voltageSince(voltage.millivolts, raw.timestampMs),
        )
    }

    /** Null for the first value and after a pause, because then the change happened at an unknown time. */
    private fun voltageSince(millivolts: Double?, nowMs: Long): Long? {
        val last = lastReadMs
        if (last == null || millivolts != lastMillivolts) {
            voltageSinceMs = nowMs.takeIf { last != null && nowMs - last in 0..MAX_SEGMENT_MS }
        }
        lastReadMs = nowMs
        lastMillivolts = millivolts
        return voltageSinceMs
    }

    /** Takes the raw sensor value. The dual-cell multiplier comes later and must never influence the unit. */
    private fun observe(rawCurrent: Int, status: ChargeStatus) {
        // Near-zero readings say nothing about unit or sign.
        if (abs(rawCurrent) < MIN_EVIDENCE) return
        when (status) {
            ChargeStatus.CHARGING -> invertedWhileCharging.push(rawCurrent < 0)
            ChargeStatus.DISCHARGING -> invertedWhileDischarging.push(rawCurrent > 0)
            else -> return
        }
        magnitudes.push(abs(rawCurrent).toDouble())
    }

    /**
     * Scale that is safe to persist. 5000..30000 is ambiguous (fast charging in mA or idling in µA): it is read as mA
     * but never persisted. A low median must not undo a stored µA calibration, because an idle µA device also reads low.
     */
    private fun provenScale(calibrated: CurrentScale?): CurrentScale? {
        if (magnitudes.size < WINDOW) return null
        val median = median(magnitudes)
        return when {
            median >= MICROAMP_THRESHOLD -> CurrentScale.MICROAMPS
            median < CERTAIN_MILLIAMPS && calibrated == null -> CurrentScale.MILLIAMPS
            else -> null
        }
    }

    private fun guessScale(rawCurrent: Int?): CurrentScale {
        val magnitude = if (magnitudes.isEmpty()) abs(rawCurrent ?: 0).toDouble() else median(magnitudes)
        return if (magnitude >= MICROAMP_THRESHOLD) CurrentScale.MICROAMPS else CurrentScale.MILLIAMPS
    }

    /**
     * Polarity that is safe to persist. Discharge evidence can replace a stored value. Charge evidence cannot:
     * under heavy load a weak charger still drains the battery, which flips the sign.
     */
    private fun provenPolarity(calibrated: CurrentPolarity?): CurrentPolarity? =
        invertedWhileDischarging.strongVote()
            ?: if (calibrated == null) invertedWhileCharging.strongVote() else null

    // shortcut: assumes signed current; a device that reports magnitude only needs its sign taken from status
    private fun guessPolarity(): CurrentPolarity {
        val votes = invertedWhileDischarging.ifEmpty { invertedWhileCharging }
        return polarityOf(inverted = votes.count { it } * 2 > votes.size)
    }

    private fun ArrayDeque<Boolean>.strongVote(): CurrentPolarity? {
        if (size < WINDOW) return null
        val inverted = count { it }
        return when {
            inverted >= STRONG_VOTES -> polarityOf(inverted = true)
            size - inverted >= STRONG_VOTES -> polarityOf(inverted = false)
            else -> null
        }
    }

    private fun polarityOf(inverted: Boolean) =
        if (inverted) CurrentPolarity.NEGATIVE_CHARGING else CurrentPolarity.POSITIVE_CHARGING

    private fun <T> ArrayDeque<T>.push(value: T) {
        addLast(value)
        if (size > WINDOW) removeFirst()
    }

    private companion object {
        const val WINDOW = 15
        const val STRONG_VOTES = 12
        const val MIN_EVIDENCE = 50

        /** Below this the unit can be stored as mA. */
        const val CERTAIN_MILLIAMPS = 5_000.0

        /** No phone charges at 30 A, so a larger raw value cannot be mA. 120 W fast charging reaches about 14 A. */
        const val MICROAMP_THRESHOLD = 30_000.0
    }
}

fun normalizeVoltage(raw: Int?, precise: Int? = null): VoltageReading {
    if (raw == null || raw <= 0) return VoltageReading(null, null, VoltageFlag.MISSING)
    if (raw < 100) {
        val better = precise?.takeIf { it >= 100 }?.let { normalizeVoltage(it) }
        if (better?.millivolts != null) return better.copy(flag = VoltageFlag.VOLTAGE_TRUNCATED_BUG)
        val mv = raw * 1000.0
        val scope = voltageScope(mv)
        return VoltageReading(mv.takeIf { scope != null }, scope, VoltageFlag.VOLTAGE_TRUNCATED_BUG, lowPrecision = true)
    }
    val mv = if (raw > 100_000) raw / 1000.0 else raw.toDouble()
    val scope = voltageScope(mv) ?: return VoltageReading(null, null, VoltageFlag.OUT_OF_RANGE)
    return VoltageReading(mv, scope, VoltageFlag.OK)
}

private fun voltageScope(mv: Double): VoltageScope? = when (mv) {
    in 2500.0..5000.0 -> VoltageScope.SINGLE_CELL
    in 5500.0..10_000.0 -> VoltageScope.PACK
    else -> null
}

private fun packMultiplier(settings: SensorSettings, scope: VoltageScope?): Double? = when {
    !settings.isDualCell || settings.topology == PackTopology.ALREADY_SCALED -> 1.0
    scope == VoltageScope.SINGLE_CELL -> 2.0
    scope == VoltageScope.PACK -> 1.0
    else -> null
}

private fun socPercent(level: Int?, scale: Int?): Double? =
    if (level == null || scale == null || level < 0 || scale <= 0) null else level * 100.0 / scale

internal fun median(values: Collection<Double>): Double {
    require(values.isNotEmpty()) { "median of no values" }
    val sorted = values.sorted()
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
}
