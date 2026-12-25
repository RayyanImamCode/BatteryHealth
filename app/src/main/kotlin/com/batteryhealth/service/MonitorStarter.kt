package com.batteryhealth.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.batteryhealth.BatteryHealthApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

object MonitorStarter {
    fun start(context: Context) {
        try {
            ContextCompat.startForegroundService(context, Intent(context, BatteryMonitorService::class.java))
            MonitorNotification.cancelRestartPrompt(context)
        } catch (e: SecurityException) {
            onDenied(context, e)
        } catch (e: IllegalStateException) {
            // Includes ForegroundServiceStartNotAllowedException (API 31+).
            onDenied(context, e)
        }
    }

    fun stop(context: Context) {
        context.stopService(Intent(context, BatteryMonitorService::class.java))
    }

    private fun onDenied(context: Context, e: RuntimeException) {
        val log = (context.applicationContext as BatteryHealthApp).container.lifecycleLog
        log.add("start failed: ${e.javaClass.simpleName}: ${e.message}")
        MonitorNotification.showRestartPrompt(context)
    }
}

/** Resumes monitoring after a reboot or an app update. Android allows a specialUse service start in both cases. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val container = (context.applicationContext as BatteryHealthApp).container
        val pending = goAsync()
        container.appScope.launch {
            try {
                if (container.monitorSettingsStore.enabled.first()) MonitorStarter.start(context)
            } finally {
                pending.finish()
            }
        }
    }
}
