package com.batteryhealth.service

import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.batteryhealth.BatteryHealthApp
import com.batteryhealth.di.AppContainer
import com.batteryhealth.widget.WidgetSchedule
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Samples the battery for as long as the user keeps monitoring on. */
class BatteryMonitorService : Service() {
    private val container: AppContainer get() = (application as BatteryHealthApp).container
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Cuts the wait between samples short, so plug and screen changes are recorded when they happen. */
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            wake.trySend(Unit)
        }
    }
    private lateinit var wakeLock: PowerManager.WakeLock
    private var looping = false
    private var lastError: String? = null
    private var lastCleanupMs = 0L
    private val widgetSchedule = WidgetSchedule()
    private var widgetPush: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BatteryHealth:charging")
            .apply { setReferenceCounted(false) }
        val events = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(this, receiver, events, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!enterForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!looping) {
            looping = true
            scope.launch { sampleLoop() }
            scope.launch { container.notificationConfig.drop(1).collect { updateNotification() } }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(receiver)
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        container.lifecycleLog.add("stopped")
        container.finishSession()
        super.onDestroy()
    }

    private fun enterForeground(): Boolean = try {
        ServiceCompat.startForeground(
            this, MonitorNotification.ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
        // Opening the app starts a running service again; logging that would push real events out of the log.
        if (!looping) container.lifecycleLog.add("ok")
        true
    } catch (e: SecurityException) {
        onForegroundDenied(e)
    } catch (e: IllegalStateException) {
        // Parent of ForegroundServiceStartNotAllowedException and MissingForegroundServiceTypeException, which
        // cannot be named here because they do not exist on API 28.
        onForegroundDenied(e)
    }

    private fun onForegroundDenied(e: RuntimeException): Boolean {
        container.lifecycleLog.add("startForeground failed: ${e.javaClass.simpleName}: ${e.message}")
        MonitorNotification.showRestartPrompt(this)
        return false
    }

    private suspend fun sampleLoop() {
        while (scope.isActive) {
            val reading = try {
                cleanUpDaily()
                container.monitor.record().also { lastError = null }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // One bad read or a full disk must not end monitoring. Log a repeating error only once.
                val error = "sample failed: ${e.javaClass.simpleName}: ${e.message}"
                if (error != lastError) container.lifecycleLog.add(error)
                lastError = error
                null
            }
            val pluggedIn = reading != null && reading.raw.plugType != 0
            holdCpuWhile(pluggedIn)
            if (reading?.raw?.screenOn != false) updateNotification()
            if (reading != null) updateWidgets(reading.raw.screenOn, pluggedIn)
            withTimeoutOrNull(if (pluggedIn) CHARGING_INTERVAL_MS else DISCHARGING_INTERVAL_MS) { wake.receive() }
        }
    }

    private suspend fun updateWidgets(screenOn: Boolean, pluggedIn: Boolean) {
        val intervalMs = container.monitorSettingsStore.widgetIntervalSeconds.first() * 1_000L
        // A slow launcher must not delay the next sample.
        if (widgetPush?.isActive != true && widgetSchedule.isDue(SystemClock.elapsedRealtime(), intervalMs, screenOn, pluggedIn)) {
            widgetPush = scope.launch { container.widgets.push() }
        }
    }

    /** Charge counting needs samples at most 30 s apart, but a phone on a charger still suspends its CPU. */
    private fun holdCpuWhile(pluggedIn: Boolean) {
        if (pluggedIn) wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS) else if (wakeLock.isHeld) wakeLock.release()
    }

    private suspend fun cleanUpDaily() {
        val now = SystemClock.elapsedRealtime()
        if (lastCleanupMs != 0L && now - lastCleanupMs < DAY_MS) return
        container.database.sampleDao().downsample(System.currentTimeMillis() - 14 * DAY_MS, bucketMs = 5 * 60_000L)
        lastCleanupMs = now
    }

    private fun buildNotification() =
        MonitorNotification.build(this, container.notificationConfig.value, container.monitor.live.value)

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(MonitorNotification.ID, buildNotification())
    }

    private companion object {
        const val CHARGING_INTERVAL_MS = 5_000L
        const val DISCHARGING_INTERVAL_MS = 15_000L

        /** Safety net only: it is renewed with every sample. */
        const val WAKE_LOCK_TIMEOUT_MS = 60_000L
        const val DAY_MS = 86_400_000L
    }
}
