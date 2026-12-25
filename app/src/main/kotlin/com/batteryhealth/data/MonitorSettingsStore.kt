package com.batteryhealth.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.batteryhealth.domain.health.Metric
import com.batteryhealth.service.MAX_EXPANDED_LINES
import com.batteryhealth.service.NotificationConfig
import com.batteryhealth.service.Separator
import com.batteryhealth.service.ViewConfig
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

val Context.monitorDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "monitor_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

val WIDGET_INTERVALS = listOf(5, 15, 30, 60)

class MonitorSettingsStore(private val dataStore: DataStore<Preferences>) {
    private val prefs = dataStore.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }

    /** True when the user turned monitoring on, even if the system has since killed the service. */
    val enabled: Flow<Boolean> = prefs.map { it[ENABLED] ?: false }

    val notification: Flow<NotificationConfig> = prefs.map(::decode)

    /** How often the home screen widgets are refreshed while the screen is on. */
    val widgetIntervalSeconds: Flow<Int> =
        prefs.map { it[WIDGET_INTERVAL]?.takeIf(WIDGET_INTERVALS::contains) ?: DEFAULT_WIDGET_INTERVAL }

    suspend fun setWidgetIntervalSeconds(seconds: Int) {
        dataStore.edit { it[WIDGET_INTERVAL] = seconds }
    }

    suspend fun setEnabled(enabled: Boolean) {
        dataStore.edit { it[ENABLED] = enabled }
    }

    suspend fun updateNotification(transform: (NotificationConfig) -> NotificationConfig) {
        dataStore.edit { prefs ->
            val new = transform(decode(prefs))
            COLLAPSED.write(prefs, new.collapsed)
            EXPANDED.write(prefs, new.expanded)
            prefs[SEPARATOR] = new.separator.name
            prefs[DECIMALS] = new.decimals
            prefs[COMPACT] = new.compactLabels
        }
    }

    private fun decode(prefs: Preferences): NotificationConfig {
        val defaults = NotificationConfig()
        val expanded = EXPANDED.read(prefs, defaults.expanded)
        return NotificationConfig(
            collapsed = COLLAPSED.read(prefs, defaults.collapsed),
            expanded = expanded.copy(metrics = expanded.metrics.take(MAX_EXPANDED_LINES)),
            separator = enumOrNull<Separator>(prefs[SEPARATOR]) ?: defaults.separator,
            decimals = (prefs[DECIMALS] ?: defaults.decimals).coerceIn(0, 2),
            compactLabels = prefs[COMPACT] ?: defaults.compactLabels,
        )
    }

    private class ViewKeys(name: String) {
        private val headerMetric = stringPreferencesKey("${name}_header_metric")
        private val headerText = stringPreferencesKey("${name}_header_text")
        private val metrics = stringPreferencesKey("${name}_metrics")

        /** An empty stored metric means "custom text", which differs from never stored. */
        fun read(prefs: Preferences, defaults: ViewConfig) = ViewConfig(
            headerMetric = if (prefs[headerMetric] == "") null else enumOrNull<Metric>(prefs[headerMetric]) ?: defaults.headerMetric,
            headerText = prefs[headerText] ?: defaults.headerText,
            metrics = prefs[metrics]?.split(',')?.mapNotNull { enumOrNull<Metric>(it) }?.distinct() ?: defaults.metrics,
        )

        fun write(prefs: MutablePreferences, view: ViewConfig) {
            prefs[headerMetric] = view.headerMetric?.name ?: ""
            prefs[headerText] = view.headerText
            prefs[metrics] = view.metrics.joinToString(",") { it.name }
        }
    }

    private companion object {
        val ENABLED = booleanPreferencesKey("enabled")
        val SEPARATOR = stringPreferencesKey("separator")
        val DECIMALS = intPreferencesKey("decimals")
        val COMPACT = booleanPreferencesKey("compact_labels")
        val COLLAPSED = ViewKeys("collapsed")
        val EXPANDED = ViewKeys("expanded")
        val WIDGET_INTERVAL = intPreferencesKey("widget_interval_seconds")
        const val DEFAULT_WIDGET_INTERVAL = 15
    }
}
