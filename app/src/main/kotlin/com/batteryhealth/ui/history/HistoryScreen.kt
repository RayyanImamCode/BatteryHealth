package com.batteryhealth.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.batteryhealth.R
import com.batteryhealth.data.db.BatterySessionEntity
import com.batteryhealth.data.db.SessionType
import com.batteryhealth.domain.health.duration
import com.batteryhealth.domain.health.number
import com.batteryhealth.ui.containerViewModel
import com.batteryhealth.ui.formatDateTime
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen(onOpen: (Long) -> Unit, snackbar: SnackbarHostState, modifier: Modifier = Modifier) {
    val viewModel = containerViewModel { HistoryViewModel(it.database.sessionDao(), it.monitor.runningSessionId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val current = state ?: return
    if (current.sessions.isEmpty()) {
        Text("Sessions appear here once monitoring has run for a minute.", modifier.padding(16.dp))
        return
    }
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(current.sessions, key = { it.id }) { session ->
            SessionCard(session, session.id == current.runningId, onOpen = { onOpen(session.id) }) {
                viewModel.setDeleted(session.id, true)
                scope.launch {
                    if (snackbar.showSnackbar("Session deleted", "Undo") == SnackbarResult.ActionPerformed) {
                        viewModel.setDeleted(session.id, false)
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionCard(session: BatterySessionEntity, running: Boolean, onOpen: () -> Unit, onDelete: () -> Unit) {
    val charge = session.type == SessionType.CHARGE
    Card(onOpen, Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(if (charge) R.drawable.ic_charging else R.drawable.ic_discharging), if (charge) "Charge" else "Discharge")
                    Text(session.socRange(), style = MaterialTheme.typography.titleMedium)
                }
                Text(formatDateTime(session.startTimestamp) + " • " + session.length(), style = MaterialTheme.typography.bodyMedium)
                Text(session.amounts(), style = MaterialTheme.typography.bodyMedium)
                Text(session.extremes(), style = MaterialTheme.typography.bodySmall)
                if (running) Text("In progress", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                if (session.qualifyingForHealth) {
                    Text("Counts toward health", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                }
            }
            // The service rewrites the running session every minute, so deleting it now would not last.
            if (!running) IconButton(onDelete) { Icon(painterResource(R.drawable.ic_delete), "Delete session") }
        }
    }
}

internal fun BatterySessionEntity.socRange() = "${number(startSoc, 0)}%\u00A0→\u00A0${number(endSoc, 0)}%"
internal fun BatterySessionEntity.length() = duration(endTimestamp - startTimestamp, false)
internal fun BatterySessionEntity.amounts() = "${number(integratedMah, 0)} mAh • ${number(integratedWh, 2)} Wh"

internal fun BatterySessionEntity.extremes(): String {
    val hours = (endTimestamp - startTimestamp) / 3_600_000.0
    return listOfNotNull(
        if (hours > 0) "avg ${number(integratedWh / hours, 1)} W" else null,
        peakW?.let { "peak ${number(it, 1)} W" },
        peakTempC?.let { "max ${number(it, 1)} °C" },
    ).joinToString(" • ")
}
