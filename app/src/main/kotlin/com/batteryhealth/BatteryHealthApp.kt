package com.batteryhealth

import android.app.Application
import com.batteryhealth.di.AppContainer
import com.batteryhealth.service.MonitorNotification

class BatteryHealthApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        MonitorNotification.createChannels(this)
    }
}
