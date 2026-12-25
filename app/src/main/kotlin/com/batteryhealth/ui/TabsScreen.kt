package com.batteryhealth.ui

import android.os.BatteryManager
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import com.batteryhealth.R
import com.batteryhealth.ui.health.HealthScreen
import com.batteryhealth.ui.history.HistoryScreen
import com.batteryhealth.ui.live.LiveScreen

private enum class Tab(val label: String, @param:DrawableRes val icon: Int) {
    CHARGING("Charging", R.drawable.ic_charging),
    DISCHARGING("Discharging", R.drawable.ic_discharging),
    HEALTH("Health", R.drawable.ic_health),
    HISTORY("History", R.drawable.ic_history),
}

@Composable
fun TabsScreen(onSettings: () -> Unit, onSetup: () -> Unit, onNotifications: () -> Unit, onSession: (Long) -> Unit) {
    val context = LocalContext.current
    // Opens on the tab that matches what the battery is doing.
    var tab by rememberSaveable {
        val charging = context.getSystemService(BatteryManager::class.java).isCharging
        mutableStateOf(if (charging) Tab.CHARGING else Tab.DISCHARGING)
    }
    val snackbar = remember { SnackbarHostState() }
    AppScreen(
        title = tab.label,
        actions = { IconButton(onSettings) { Icon(painterResource(R.drawable.ic_settings), "Settings") } },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach {
                    NavigationBarItem(
                        selected = it == tab,
                        onClick = { tab = it },
                        icon = { Icon(painterResource(it.icon), null) },
                        label = { Text(it.label, maxLines = 1) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val modifier = Modifier.padding(padding)
        when (tab) {
            Tab.CHARGING -> LiveScreen(charging = true, onNotifications, modifier)
            Tab.DISCHARGING -> LiveScreen(charging = false, onNotifications, modifier)
            Tab.HEALTH -> HealthScreen(onSetup, modifier)
            Tab.HISTORY -> HistoryScreen(onSession, snackbar, modifier)
        }
    }
}
