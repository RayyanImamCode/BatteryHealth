package com.batteryhealth.widget

import android.content.Context
import android.text.format.DateFormat
import android.util.Log
import androidx.glance.GlanceId
import androidx.glance.appwidget.updateAll
import com.batteryhealth.domain.health.LiveStats
import java.util.Date
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the widgets show, and the clock time it was read. */
data class WidgetSnapshot(val stats: LiveStats, val time: String)

/** Copies live values to the widgets only when asked, so the widgets do not follow every sample. */
class WidgetUpdater(private val context: Context, private val live: StateFlow<LiveStats?>) {
    private val _shown = MutableStateFlow<WidgetSnapshot?>(null)

    /** Null while nothing is monitored. */
    val shown: StateFlow<WidgetSnapshot?> = _shown.asStateFlow()

    /** Refreshes all widgets, or only [id], which Glance may not list yet while it is being added. */
    suspend fun push(id: GlanceId? = null) {
        _shown.value = live.value?.let { WidgetSnapshot(it, DateFormat.getTimeFormat(context).format(Date())) }
        try {
            if (id != null) {
                BatteryWidget().update(context, id)
                return
            }
            BatteryWidget().updateAll(context)
            // Glance ends a session after 45 s and silently loses an update that arrives at that moment, which the
            // 5 s and 15 s intervals can hit. A repeat starts a new session then, and otherwise resends the same values.
            delay(SESSION_CLOSE_MS)
            BatteryWidget().updateAll(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A launcher problem must never end monitoring.
            Log.e("BatteryHealth", "widget update failed", e)
        }
    }

    private companion object {
        const val SESSION_CLOSE_MS = 1_500L
    }
}

/** Decides when the running service refreshes the widgets. */
class WidgetSchedule {
    private var lastMs: Long? = null
    private var lastPluggedIn = false

    /** Never with the screen off. A plug change shows at once; everything else waits for the interval. */
    fun isDue(nowMs: Long, intervalMs: Long, screenOn: Boolean, pluggedIn: Boolean): Boolean {
        if (!screenOn) {
            lastMs = null
            return false
        }
        val last = lastMs
        if (last != null && pluggedIn == lastPluggedIn && nowMs - last < intervalMs) return false
        lastMs = nowMs
        lastPluggedIn = pluggedIn
        return true
    }
}
