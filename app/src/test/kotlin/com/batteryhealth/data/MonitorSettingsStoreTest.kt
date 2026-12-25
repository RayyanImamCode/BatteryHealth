package com.batteryhealth.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.batteryhealth.domain.health.Metric
import com.batteryhealth.service.NotificationConfig
import com.batteryhealth.service.Separator
import com.batteryhealth.service.ViewConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorSettingsStoreTest {
    private val dataStore = InMemoryDataStore()
    private val store = MonitorSettingsStore(dataStore)

    @Test fun `monitoring is off and the layout is default until changed`() = runTest {
        assertFalse(store.enabled.first())
        assertEquals(NotificationConfig(), store.notification.first())
        store.setEnabled(true)
        assertTrue(store.enabled.first())
    }

    @Test fun `every field survives a round trip including custom text and no metrics`() = runTest {
        val custom = NotificationConfig(
            collapsed = ViewConfig(null, "My phone, 100%", emptyList()),
            expanded = ViewConfig(Metric.HEALTH, "", listOf(Metric.VOLTAGE, Metric.SOC)),
            separator = Separator.PIPE,
            decimals = 2,
            compactLabels = false,
        )
        store.updateNotification { custom }
        assertEquals(custom, store.notification.first())
    }

    @Test fun `widget interval keeps only offered values`() = runTest {
        assertEquals(15, store.widgetIntervalSeconds.first())
        store.setWidgetIntervalSeconds(60)
        assertEquals(60, store.widgetIntervalSeconds.first())
        store.setWidgetIntervalSeconds(0)
        assertEquals(15, store.widgetIntervalSeconds.first())
    }

    @Test fun `damaged values are repaired on read`() = runTest {
        dataStore.edit {
            it[stringPreferencesKey("expanded_metrics")] = "SOC,GONE,SOC,VOLTAGE,POWER,HEALTH"
            it[stringPreferencesKey("collapsed_header_metric")] = "GONE"
            it[stringPreferencesKey("separator")] = "COMMA"
            it[intPreferencesKey("decimals")] = 9
        }
        val config = store.notification.first()
        assertEquals(listOf(Metric.SOC, Metric.VOLTAGE, Metric.POWER), config.expanded.metrics)
        assertEquals(Metric.SOC, config.collapsed.headerMetric)
        assertEquals(Separator.DOT, config.separator)
        assertEquals(2, config.decimals)
    }
}
