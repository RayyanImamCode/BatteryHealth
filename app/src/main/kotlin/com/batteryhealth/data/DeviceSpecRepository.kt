package com.batteryhealth.data

import android.content.Context
import android.util.Log
import com.batteryhealth.domain.health.DesignCapacity
import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class DeviceSpec(
    val name: String,
    val typicalMah: Int,
    val ratedMah: Int?,
    /** Typical, like [typicalMah]. */
    val energyWh: Double?,
    val dualCell: Boolean,
    val ratedWh: Double? = null,
) {
    val design get() = DesignCapacity(typicalMah.toDouble(), energyWh)
}

/** An online lookup can replace the bundled list behind this interface. */
interface DeviceSpecRepository {
    /** Null when the phone is unknown; the user then enters the values. */
    fun find(model: String): DeviceSpec?
}

class BundledDeviceSpecRepository(private val readJson: () -> String) : DeviceSpecRepository {
    constructor(context: Context) : this({
        context.assets.open("device_battery_specs.json").bufferedReader().use { it.readText() }
    })

    override fun find(model: String): DeviceSpec? = try {
        val entries = JSONArray(readJson())
        (0 until entries.length()).map(entries::getJSONObject).find { it.matches(model) }?.toSpec()
    } catch (e: IOException) {
        unreadable(e)
    } catch (e: JSONException) {
        unreadable(e)
    }

    private fun unreadable(e: Exception): DeviceSpec? {
        Log.e("DeviceSpec", "bundled battery specs are unreadable", e)
        return null
    }

    /** Samsung adds a region letter to its model codes, so those entries match by prefix. */
    private fun JSONObject.matches(model: String): Boolean {
        val models = optJSONArray("models")
        if (models != null && (0 until models.length()).any { models.getString(it).equals(model, ignoreCase = true) }) return true
        return has("modelPrefix") && model.startsWith(getString("modelPrefix"), ignoreCase = true)
    }

    private fun JSONObject.toSpec() = DeviceSpec(
        name = getString("name"),
        typicalMah = getInt("typicalMah"),
        ratedMah = if (has("ratedMah")) getInt("ratedMah") else null,
        energyWh = if (has("energyWh")) getDouble("energyWh") else null,
        dualCell = getBoolean("dualCell"),
        ratedWh = if (has("ratedWh")) getDouble("ratedWh") else null,
    )
}
