package com.batteryhealth.ui.diagnostics

import com.batteryhealth.domain.health.CurrentPolarity
import com.batteryhealth.domain.health.NormalizedReading
import com.batteryhealth.domain.health.VoltageFlag
import com.batteryhealth.domain.health.currentLabel
import com.batteryhealth.domain.health.packCurrentDetail
import java.util.Locale

data class DiagnosticRow(val label: String, val raw: String, val normalized: String, val warning: Boolean = false)

private const val NONE = "—"

fun diagnosticRows(r: NormalizedReading): List<DiagnosticRow> = listOfNotNull(
    DiagnosticRow(
        "EXTRA_VOLTAGE",
        raw = r.raw.rawVoltage.orNone(),
        normalized = (r.voltage.millivolts?.let { "${"%.0f".format(Locale.ROOT, it)} mV" } ?: NONE) +
            if (r.voltage.flag == VoltageFlag.OK) "" else "\n${r.voltage.flag}",
        warning = r.voltage.flag != VoltageFlag.OK,
    ),
    // Only read when EXTRA_VOLTAGE is truncated, so it is only worth a row then.
    if (r.voltage.flag == VoltageFlag.VOLTAGE_TRUNCATED_BUG) {
        DiagnosticRow(
            "Precise voltage",
            raw = r.raw.preciseVoltage.orNone(),
            normalized = if (r.voltage.lowPrecision) "Unavailable: whole volts only" else "Used instead",
            warning = r.voltage.lowPrecision,
        )
    } else {
        null
    },
    DiagnosticRow(
        "CURRENT_NOW", r.raw.rawCurrent.orNone(),
        r.currentMa?.let { listOfNotNull(packCurrentDetail(it, r.packMultiplier), currentLabel(it, r.packMultiplier)).joinToString("\n") }
            ?: NONE,
    ),
    DiagnosticRow("Pack power", NONE, r.powerW?.let { "${"%+.2f".format(Locale.ROOT, it)} W" } ?: NONE),
    DiagnosticRow("Detected scale", NONE, if (r.scale.unitsPerMa == 1.0) "mA" else "µA"),
    DiagnosticRow(
        "Polarity inversion", NONE, if (r.polarity == CurrentPolarity.NEGATIVE_CHARGING) "Active" else "Off",
    ),
    DiagnosticRow(
        "Dual-cell multiplier", NONE,
        when (r.packMultiplier) {
            null -> "Unknown: no usable voltage"
            1.0 -> "Off"
            else -> "Active (2×)"
        },
        warning = r.packMultiplier == null,
    ),
    DiagnosticRow("Status", r.raw.status.name, r.socPercent?.let { "${"%.0f".format(Locale.ROOT, it)}%" } ?: NONE),
    DiagnosticRow("Temperature", r.raw.temperatureDeciC.orNone(), r.tempC?.let { "$it °C" } ?: NONE),
    DiagnosticRow("CHARGE_COUNTER", r.raw.chargeCounterUah.orNone(), "Raw BMS value, not used for health"),
    r.raw.cycleCount?.let { DiagnosticRow("EXTRA_CYCLE_COUNT", "$it", "REPORTED") },
)

private fun Int?.orNone() = this?.toString() ?: NONE
