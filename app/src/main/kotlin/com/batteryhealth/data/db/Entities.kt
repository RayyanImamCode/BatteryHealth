package com.batteryhealth.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.batteryhealth.domain.health.ChargeStatus

@Entity(tableName = "battery_samples", indices = [Index("timestamp")])
data class BatterySampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val level: Double?,
    val status: ChargeStatus,
    val rawVoltage: Int?,
    val normalizedVoltageMv: Double?,
    val rawCurrent: Int?,
    val normalizedCurrentMa: Double?,
    val powerW: Double?,
    val tempC: Double?,
    val screenOn: Boolean,
    val chargeCounterUah: Int?,
    val plugType: Int,
    /** [normalizedVoltageMv] is only whole volts, because no precise source was available. A real 4.000 V is false. */
    @ColumnInfo(defaultValue = "0") val isTruncatedVoltage: Boolean = false,
)

enum class SessionType { CHARGE, DISCHARGE }

/** Rewritten every minute while the session runs, so a killed process loses at most the last minute. */
@Entity(tableName = "battery_sessions", indices = [Index("startTimestamp")])
data class BatterySessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: SessionType,
    val startTimestamp: Long,
    val endTimestamp: Long,
    val startSoc: Double,
    val endSoc: Double,
    val integratedMah: Double,
    val integratedWh: Double,
    val peakW: Double?,
    val peakTempC: Double?,
    val avgCurrentMa: Double?,
    val gapRatio: Double,
    /** SoC change inside measured segments; can be less than endSoc - startSoc. */
    val coveredSoc: Double,
    val qualifyingForHealth: Boolean,
    /** Weight in the SoH mean. Null when the session does not qualify. */
    val healthWeight: Double?,
    val estimatedCapacityMah: Double?,
    val estimatedEnergyWh: Double?,
    val chargingAbove35Ms: Long,
    val chargingAbove40Ms: Long,
    val above80SocMs: Long,
    @ColumnInfo(defaultValue = "0") val screenOnMs: Long = 0,
    @ColumnInfo(defaultValue = "0") val screenOnMeasuredMs: Long = 0,
    @ColumnInfo(defaultValue = "0") val screenOnMah: Double = 0.0,
    @ColumnInfo(defaultValue = "0") val screenOffMs: Long = 0,
    @ColumnInfo(defaultValue = "0") val screenOffMeasuredMs: Long = 0,
    @ColumnInfo(defaultValue = "0") val screenOffMah: Double = 0.0,
    val userDeleted: Boolean = false,
)

/** Mean of the samples in one bucket. [x] is the bucket number or the SoC, depending on the query. */
data class SampleAverage(
    val x: Double,
    val voltageMv: Double?,
    val currentMa: Double?,
    val powerW: Double?,
    val tempC: Double?,
)

@Entity(tableName = "internal_resistance_samples", indices = [Index("timestamp")])
data class InternalResistanceSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val soc: Double,
    val tempC: Double,
    val rIntMohm: Double,
)

@Entity(tableName = "diagnostic_logs", indices = [Index("tag", "timestamp")])
data class DiagnosticLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val tag: String,
    val message: String,
)
