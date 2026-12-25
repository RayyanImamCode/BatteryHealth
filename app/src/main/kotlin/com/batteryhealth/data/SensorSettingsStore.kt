package com.batteryhealth.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.batteryhealth.domain.health.CurrentPolarity
import com.batteryhealth.domain.health.CurrentScale
import com.batteryhealth.domain.health.PackTopology
import com.batteryhealth.domain.health.SensorSettings
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

val Context.sensorDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "sensor_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** [defaults] fills every value that was never stored. */
class SensorSettingsStore(
    private val dataStore: DataStore<Preferences>,
    private val defaults: SensorSettings,
) {
    val settings: Flow<SensorSettings> = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map(::decode)

    suspend fun update(transform: (SensorSettings) -> SensorSettings) {
        dataStore.edit { prefs ->
            val new = transform(decode(prefs))
            prefs[DUAL_CELL] = new.isDualCell
            prefs[TOPOLOGY] = new.topology.name
            prefs.setOrRemove(SCALE, new.calibratedScale)
            prefs.setOrRemove(POLARITY, new.calibratedPolarity)
            prefs.setOrRemove(SCALE_OVERRIDE, new.scaleOverride)
            prefs.setOrRemove(POLARITY_OVERRIDE, new.polarityOverride)
        }
    }

    private fun decode(prefs: Preferences) = SensorSettings(
        isDualCell = prefs[DUAL_CELL] ?: defaults.isDualCell,
        topology = prefs.enum<PackTopology>(TOPOLOGY) ?: defaults.topology,
        calibratedScale = prefs.enum<CurrentScale>(SCALE) ?: defaults.calibratedScale,
        calibratedPolarity = prefs.enum<CurrentPolarity>(POLARITY) ?: defaults.calibratedPolarity,
        scaleOverride = prefs.enum<CurrentScale>(SCALE_OVERRIDE) ?: defaults.scaleOverride,
        polarityOverride = prefs.enum<CurrentPolarity>(POLARITY_OVERRIDE) ?: defaults.polarityOverride,
    )

    private inline fun <reified E : Enum<E>> Preferences.enum(key: Preferences.Key<String>): E? = enumOrNull<E>(this[key])

    private fun MutablePreferences.setOrRemove(key: Preferences.Key<String>, value: Enum<*>?) {
        if (value == null) remove(key) else this[key] = value.name
    }

    private companion object {
        val DUAL_CELL = booleanPreferencesKey("dual_cell")
        val TOPOLOGY = stringPreferencesKey("topology")
        val SCALE = stringPreferencesKey("scale")
        val POLARITY = stringPreferencesKey("polarity")
        val SCALE_OVERRIDE = stringPreferencesKey("scale_override")
        val POLARITY_OVERRIDE = stringPreferencesKey("polarity_override")
    }
}

/** An unknown stored name reads as absent instead of crashing. */
internal inline fun <reified E : Enum<E>> enumOrNull(name: String?): E? = enumValues<E>().find { it.name == name }
