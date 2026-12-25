package com.batteryhealth.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.batteryhealth.BatteryHealthApp
import com.batteryhealth.service.MonitorStarter
import com.batteryhealth.ui.diagnostics.DiagnosticsScreen
import com.batteryhealth.ui.history.SessionDetailScreen
import com.batteryhealth.ui.settings.NotificationSettingsScreen
import com.batteryhealth.ui.settings.SettingsScreen
import com.batteryhealth.ui.setup.SetupScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                val profile = (application as BatteryHealthApp).container.profileStore
                val start by produceState<String?>(null) { value = if (profile.setupDone.first()) "tabs" else "setup" }
                start?.let { Screens(it) }
            }
        }
    }

    /** Brings monitoring back if the system killed the service since the last visit. */
    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            val settings = (application as BatteryHealthApp).container.monitorSettingsStore
            if (settings.enabled.first()) MonitorStarter.start(this@MainActivity)
        }
    }
}

@Composable
private fun Screens(start: String) {
    val nav = rememberNavController()
    val back: () -> Unit = { nav.popBackStack() }
    NavHost(nav, startDestination = start) {
        composable("tabs") {
            TabsScreen(
                onSettings = { nav.navigate("settings") },
                onSetup = { nav.navigate("setup") },
                onNotifications = { nav.navigate("notifications") },
                onSession = { nav.navigate("session/$it") },
            )
        }
        composable("setup") {
            val first = nav.previousBackStackEntry == null
            SetupScreen(
                onBack = if (first) null else back,
                onDone = { if (first) nav.navigate("tabs") { popUpTo("setup") { inclusive = true } } else back() },
            )
        }
        composable("settings") {
            SettingsScreen(
                onBack = back,
                onSetup = { nav.navigate("setup") },
                onNotifications = { nav.navigate("notifications") },
                onDiagnostics = { nav.navigate("diagnostics") },
            )
        }
        composable("notifications") { NotificationSettingsScreen(back) }
        composable("diagnostics") { DiagnosticsScreen(back) }
        composable("session/{id}", listOf(navArgument("id") { type = NavType.LongType })) { entry ->
            SessionDetailScreen(entry.arguments!!.getLong("id"), back)
        }
    }
}
