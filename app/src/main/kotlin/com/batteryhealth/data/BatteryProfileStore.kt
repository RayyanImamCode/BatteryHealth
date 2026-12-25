package com.batteryhealth.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import com.batteryhealth.domain.health.DesignCapacity
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** The design capacity the user confirmed. [default] applies until then. */
class BatteryProfileStore(private val dataStore: DataStore<Preferences>, private val default: DesignCapacity?) {
    private val prefs = dataStore.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }

    val design: Flow<DesignCapacity?> = prefs.map { p ->
        // A damaged value must not crash the monitoring service.
        val mah = p[MAH]?.takeIf { it > 0 } ?: return@map default
        DesignCapacity(mah, p[WH]?.takeIf { it > 0 })
    }

    val setupDone: Flow<Boolean> = prefs.map { it[SETUP_DONE] ?: false }

    suspend fun completeSetup(design: DesignCapacity) {
        dataStore.edit { p ->
            p[MAH] = design.mah
            if (design.wh == null) p.remove(WH) else p[WH] = design.wh
            p[SETUP_DONE] = true
        }
    }

    private companion object {
        val MAH = doublePreferencesKey("design_mah")
        val WH = doublePreferencesKey("design_wh")
        val SETUP_DONE = booleanPreferencesKey("setup_done")
    }
}
