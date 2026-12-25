package com.batteryhealth.data

import android.util.Log
import com.batteryhealth.data.db.DiagnosticLogDao
import com.batteryhealth.data.db.DiagnosticLogEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** Last 20 foreground-service events, kept in the database and mirrored to logcat. */
class LifecycleLog(private val dao: DiagnosticLogDao, private val scope: CoroutineScope) {
    val latest: Flow<List<DiagnosticLogEntity>> = dao.observeLatest(TAG, SIZE)

    fun add(message: String) {
        Log.i(TAG, message)
        val entry = DiagnosticLogEntity(timestamp = System.currentTimeMillis(), tag = TAG, message = message)
        scope.launch {
            // Logging must never take the service down, for example when storage is full.
            runCatching { dao.insertAndTrim(entry, SIZE) }.onFailure { Log.e(TAG, "could not store log", it) }
        }
    }

    private companion object {
        const val TAG = "SVC_FOREGROUND"
        const val SIZE = 20
    }
}
