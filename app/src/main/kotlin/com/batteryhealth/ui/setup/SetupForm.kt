package com.batteryhealth.ui.setup

import com.batteryhealth.domain.health.DesignCapacity

/** Text exactly as typed. [dualCell] is null until known or chosen. */
data class SetupForm(val mah: String = "", val wh: String = "", val dualCell: Boolean? = null) {
    val mahError: String? get() = if (parsedMah == null) "Enter 500 to 30000 mAh" else null

    /** Energy is optional, but a value that contradicts the capacity is a typing mistake. */
    val whError: String?
        get() {
            if (wh.isBlank()) return null
            val value = parse(wh) ?: return "Enter a number or leave it empty"
            val capacity = parsedMah ?: return null
            return if (value / capacity * 1000 in 3.0..4.6) null else "Does not match the capacity"
        }

    /** Null while something is missing or wrong. */
    val design: DesignCapacity?
        get() = if (mahError != null || whError != null) null else DesignCapacity(parsedMah!!, parse(wh))

    val complete: Boolean get() = design != null && dualCell != null

    private val parsedMah: Double? get() = parse(mah)?.takeIf { it in 500.0..30_000.0 }

    private fun parse(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
}
