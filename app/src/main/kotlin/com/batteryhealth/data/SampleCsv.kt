package com.batteryhealth.data

import com.batteryhealth.data.db.BatterySampleEntity

const val SAMPLE_CSV_HEADER = "timestamp_ms,level_percent,status,raw_voltage,voltage_mv,raw_current,current_ma," +
    "power_w,temp_c,screen_on,charge_counter_uah,plug_type,is_truncated_voltage"

/** Unknown values are left empty. */
fun BatterySampleEntity.toCsvLine(): String = listOf(
    timestamp, level, status, rawVoltage, normalizedVoltageMv, rawCurrent, normalizedCurrentMa,
    powerW, tempC, screenOn, chargeCounterUah, plugType,
    isTruncatedVoltage,
).joinToString(",") { it?.toString() ?: "" }
