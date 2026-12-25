package com.batteryhealth.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.batteryhealth.domain.health.ChargeStatus
import com.batteryhealth.domain.health.RawBatteryReading
import java.io.File
import java.io.IOException

class AndroidBatteryDataSource(private val context: Context) : BatteryDataSource {
    private val batteryManager = context.getSystemService(BatteryManager::class.java)
    private val powerManager = context.getSystemService(PowerManager::class.java)

    @Volatile
    private var sysfsBlocked = false

    override fun read(): RawBatteryReading? {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val voltage = intent.intExtra(BatteryManager.EXTRA_VOLTAGE)
        return RawBatteryReading(
            timestampMs = System.currentTimeMillis(),
            level = intent.intExtra(BatteryManager.EXTRA_LEVEL),
            scale = intent.intExtra(BatteryManager.EXTRA_SCALE),
            status = when (intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
                BatteryManager.BATTERY_STATUS_CHARGING -> ChargeStatus.CHARGING
                BatteryManager.BATTERY_STATUS_DISCHARGING -> ChargeStatus.DISCHARGING
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> ChargeStatus.NOT_CHARGING
                BatteryManager.BATTERY_STATUS_FULL -> ChargeStatus.FULL
                else -> ChargeStatus.UNKNOWN
            },
            rawVoltage = voltage,
            preciseVoltage = if (voltage != null && voltage in 1..99) {
                intent.intExtra(OPLUS_EXTRA_VOLTAGE_MV)?.takeIf { it > 0 } ?: readSysfsVoltage()
            } else {
                null
            },
            rawCurrent = property(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW),
            temperatureDeciC = intent.intExtra(BatteryManager.EXTRA_TEMPERATURE),
            chargeCounterUah = property(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER),
            cycleCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                intent.intExtra(BatteryManager.EXTRA_CYCLE_COUNT)?.takeIf { it >= 0 }
            } else {
                null
            },
            plugType = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
            screenOn = powerManager.isInteractive,
        )
    }

    private fun Intent.intExtra(name: String): Int? = if (hasExtra(name)) getIntExtra(name, 0) else null

    /** Unsupported properties come back as Int.MIN_VALUE. */
    private fun property(id: Int): Int? = batteryManager.getIntProperty(id).takeIf { it != Int.MIN_VALUE }

    /** Last resort for a truncated EXTRA_VOLTAGE. SELinux may deny it, so stop after one refusal. */
    private fun readSysfsVoltage(): Int? {
        if (sysfsBlocked) return null
        return try {
            File(SYSFS_VOLTAGE).readText().trim().toIntOrNull()
        } catch (e: IOException) {
            blockSysfs(e)
        } catch (e: SecurityException) {
            blockSysfs(e)
        }
    }

    private fun blockSysfs(cause: Exception): Int? {
        sysfsBlocked = true
        Log.w("BatteryDataSource", "sysfs voltage unavailable, using truncated EXTRA_VOLTAGE", cause)
        return null
    }

    private companion object {
        /** Undocumented realme/OPPO extra: single-cell mV. Seen on RMX5085, Android 17, next to EXTRA_VOLTAGE = 4. */
        const val OPLUS_EXTRA_VOLTAGE_MV = "battery_now_voltage_type"
        const val SYSFS_VOLTAGE = "/sys/class/power_supply/battery/voltage_now"
    }
}
