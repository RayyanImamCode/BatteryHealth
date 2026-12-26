package com.batteryhealth.di

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.room.Room
import com.batteryhealth.data.AndroidBatteryDataSource
import com.batteryhealth.data.BatteryDataSource
import com.batteryhealth.data.BatteryMonitor
import com.batteryhealth.data.BatteryProfileStore
import com.batteryhealth.data.BundledDeviceSpecRepository
import com.batteryhealth.data.DeviceSpec
import com.batteryhealth.data.HealthRepository
import com.batteryhealth.data.LifecycleLog
import com.batteryhealth.data.MonitorSettingsStore
import com.batteryhealth.data.SensorSettingsStore
import com.batteryhealth.data.db.BatteryDatabase
import com.batteryhealth.data.monitorDataStore
import com.batteryhealth.data.sensorDataStore
import com.batteryhealth.domain.health.DesignCapacity
import com.batteryhealth.domain.health.HealthSummary
import com.batteryhealth.domain.health.MahPerPercent
import com.batteryhealth.domain.health.SensorNormalizer
import com.batteryhealth.domain.health.SensorSettings
import com.batteryhealth.service.NotificationConfig
import com.batteryhealth.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    /** Lives as long as the process, for work that must outlast a screen or the service. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database: BatteryDatabase by lazy {
        Room.databaseBuilder(appContext, BatteryDatabase::class.java, "battery.db").build()
    }
    val batteryDataSource: BatteryDataSource by lazy { AndroidBatteryDataSource(appContext) }
    val sensorSettingsStore: SensorSettingsStore by lazy {
        SensorSettingsStore(appContext.sensorDataStore, sensorDefaults())
    }
    val monitorSettingsStore: MonitorSettingsStore by lazy { MonitorSettingsStore(appContext.monitorDataStore) }

    /** What the bundled list knows about this phone. */
    val deviceSpec: DeviceSpec? by lazy { BundledDeviceSpecRepository(appContext).find(Build.MODEL) }
    val profileStore: BatteryProfileStore by lazy { BatteryProfileStore(appContext.sensorDataStore, deviceSpec?.design) }
    val design: StateFlow<DesignCapacity?> by lazy { profileStore.design.stateIn(appScope, SharingStarted.Eagerly, null) }
    private val healthRepository by lazy { HealthRepository(database.sessionDao(), design) }
    val health: StateFlow<HealthSummary?> by lazy { healthRepository.summary.stateIn(appScope, SharingStarted.Eagerly, null) }
    val mahPerPercent: StateFlow<MahPerPercent?> by lazy {
        healthRepository.mahPerPercent.stateIn(appScope, SharingStarted.Eagerly, null)
    }

    val monitor: BatteryMonitor by lazy {
        BatteryMonitor(
            dataSource = batteryDataSource,
            normalizer = SensorNormalizer(),
            settingsStore = sensorSettingsStore,
            sampleDao = database.sampleDao(),
            sessionDao = database.sessionDao(),
            resistanceDao = database.resistanceDao(),
            health = health,
            mahPerPercent = mahPerPercent,
        )
    }
    val widgets: WidgetUpdater by lazy { WidgetUpdater(appContext, monitor.live) }
    val lifecycleLog: LifecycleLog by lazy { LifecycleLog(database.diagnosticLogDao(), appScope) }

    /** Kept hot because startForeground() needs a notification at once, without waiting for storage. */
    val notificationConfig: StateFlow<NotificationConfig> by lazy {
        monitorSettingsStore.notification.stateIn(appScope, SharingStarted.Eagerly, NotificationConfig())
    }

    private fun sensorDefaults(): SensorSettings {
        val defaults = SensorSettings.defaultFor(Build.MODEL)
        return defaults.copy(isDualCell = deviceSpec?.dualCell ?: defaults.isDualCell)
    }

    fun finishSession() {
        appScope.launch {
            runCatching { monitor.finish() }.onFailure { Log.e("BatteryHealth", "could not store session", it) }
            // Without this the widgets would keep showing the last values as if they were live.
            widgets.push()
        }
    }
}
