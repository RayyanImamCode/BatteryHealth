package com.batteryhealth.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.batteryhealth.domain.health.CurrentPolarity
import com.batteryhealth.domain.health.CurrentScale
import com.batteryhealth.domain.health.PackTopology
import com.batteryhealth.domain.health.SensorSettings
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SensorSettingsStoreTest {
    private val defaults = SensorSettings.defaultFor("RMX5085")

    private fun dataStore() = InMemoryDataStore()

    @Test fun `empty store returns the device defaults`() = runTest {
        assertEquals(defaults, SensorSettingsStore(dataStore(), defaults).settings.first())
    }

    @Test fun `every field survives a round trip and overrides can be cleared`() = runTest {
        val store = SensorSettingsStore(dataStore(), defaults)
        val custom = SensorSettings(
            isDualCell = false,
            topology = PackTopology.ALREADY_SCALED,
            calibratedScale = CurrentScale.MICROAMPS,
            calibratedPolarity = CurrentPolarity.POSITIVE_CHARGING,
            scaleOverride = CurrentScale.MILLIAMPS,
            polarityOverride = CurrentPolarity.NEGATIVE_CHARGING,
        )
        store.update { custom }
        assertEquals(custom, store.settings.first())

        store.update { it.copy(scaleOverride = null, polarityOverride = null) }
        assertEquals(custom.copy(scaleOverride = null, polarityOverride = null), store.settings.first())
    }

    @Test fun `unknown enum name falls back to the default`() = runTest {
        val dataStore = dataStore()
        dataStore.edit { it[stringPreferencesKey("scale")] = "NANOAMPS" }
        assertEquals(defaults, SensorSettingsStore(dataStore, defaults).settings.first())
    }

    @Test fun `unreadable file falls back to the defaults`() = runTest {
        val broken = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow { throw IOException("disk") }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = error("unused")
        }
        assertEquals(defaults, SensorSettingsStore(broken, defaults).settings.first())
    }
}
