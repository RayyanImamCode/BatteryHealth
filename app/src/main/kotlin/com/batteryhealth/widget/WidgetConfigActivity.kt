package com.batteryhealth.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.batteryhealth.data.WIDGET_INTERVALS
import com.batteryhealth.di.AppContainer
import com.batteryhealth.domain.health.LiveStats
import com.batteryhealth.service.Separator
import com.batteryhealth.ui.AppScreen
import com.batteryhealth.ui.AppTheme
import com.batteryhealth.ui.CardColumn
import com.batteryhealth.ui.ChoiceRow
import com.batteryhealth.ui.SectionCard
import com.batteryhealth.ui.containerViewModel
import com.batteryhealth.ui.settings.MetricPicker
import com.batteryhealth.ui.settings.SAMPLE_STATS
import com.batteryhealth.ui.settings.SwitchRow
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Opened by the launcher when a widget is added, and from Settings or the launcher menu to change one later. */
class WidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        // Leaving without saving tells the launcher not to add the widget.
        setResult(RESULT_CANCELED, result)
        // Any app can open this screen, so accept only a widget that is really ours.
        val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)?.provider
        if (provider?.packageName != packageName) {
            finish()
            return
        }
        val glanceId = GlanceAppWidgetManager(this).getGlanceIdBy(widgetId)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                WidgetConfigScreen(glanceId, onBack = ::finish) {
                    setResult(RESULT_OK, result)
                    finish()
                }
            }
        }
    }

    companion object {
        fun intent(context: Context, widgetId: Int): Intent = Intent(context, WidgetConfigActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
    }
}

data class WidgetConfigState(
    val config: WidgetConfig,
    val intervalSeconds: Int,
    val saved: Boolean = false,
    val failed: Boolean = false,
)

class WidgetConfigViewModel(
    private val context: Context,
    private val id: GlanceId,
    private val container: AppContainer,
) : ViewModel() {
    private val store = container.monitorSettingsStore
    private val _state = MutableStateFlow<WidgetConfigState?>(null)

    /** Null until the stored settings are loaded. */
    val state: StateFlow<WidgetConfigState?> = _state.asStateFlow()
    val live: StateFlow<LiveStats?> = container.monitor.live

    init {
        viewModelScope.launch {
            val config = try {
                BatteryWidget().getAppWidgetState<Preferences>(context, id).toWidgetConfig()
            } catch (e: IOException) {
                Log.e("BatteryHealth", "could not read widget settings", e)
                WidgetConfig()
            }
            _state.value = WidgetConfigState(config, store.widgetIntervalSeconds.first())
        }
    }

    fun change(transform: (WidgetConfig) -> WidgetConfig) =
        _state.update { it?.copy(config = transform(it.config)) }

    fun setInterval(seconds: Int) = _state.update { it?.copy(intervalSeconds = seconds) }

    fun save() {
        val current = _state.value ?: return
        viewModelScope.launch {
            try {
                updateAppWidgetState(context, id) { it.write(current.config) }
                store.setWidgetIntervalSeconds(current.intervalSeconds)
            } catch (e: IOException) {
                Log.e("BatteryHealth", "could not store widget settings", e)
                _state.update { it?.copy(failed = true) }
                return@launch
            }
            container.widgets.push(id)
            _state.update { it?.copy(saved = true) }
        }
    }

    fun failureShown() = _state.update { it?.copy(failed = false) }
}

@Composable
private fun WidgetConfigScreen(id: GlanceId, onBack: () -> Unit, onSaved: () -> Unit) {
    val context = LocalContext.current
    val viewModel = containerViewModel { WidgetConfigViewModel(context.applicationContext, id, it) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val live by viewModel.live.collectAsStateWithLifecycle()
    LaunchedEffect(state?.saved, state?.failed) {
        if (state?.saved == true) onSaved()
        if (state?.failed == true) {
            Toast.makeText(context, "Could not save. Is the storage full?", Toast.LENGTH_LONG).show()
            viewModel.failureShown()
        }
    }

    AppScreen(
        "Widget",
        onBack,
        bottomBar = {
            Button(viewModel::save, Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), enabled = state != null) {
                Text("Save")
            }
        },
    ) { padding ->
        val current = state ?: return@AppScreen
        val config = current.config
        CardColumn(Modifier.padding(padding)) {
            var preview by rememberSaveable { mutableStateOf(PreviewSize.LARGE) }
            WidgetPreview(config, live ?: SAMPLE_STATS, preview.size)
            ChoiceRow(PreviewSize.entries.map { it to it.label }, preview) { preview = it }
            SectionCard("Metrics") {
                Text("The smallest size shows the first two.", style = MaterialTheme.typography.bodySmall)
                MetricPicker(config.metrics, WIDGET_METRICS) { edit -> viewModel.change { it.copy(metrics = edit(it.metrics)) } }
            }
            SectionCard("Format") {
                Text("Separator")
                ChoiceRow(Separator.entries.map { it to it.text.trim() }, config.separator) { choice ->
                    viewModel.change { it.copy(separator = choice) }
                }
                SwitchRow("Compact labels", "Long labels are shortened anyway where they do not fit", config.compactLabels) { on ->
                    viewModel.change { it.copy(compactLabels = on) }
                }
                Text("Background opacity: ${config.opacityPercent}%")
                val slider = rememberSliderState(config.opacityPercent.toFloat(), steps = 9, trackRange = 0f..100f)
                Slider(slider, onValueChange = { value ->
                    slider.value = value
                    viewModel.change { it.copy(opacityPercent = value.roundToInt()) }
                })
            }
            SectionCard("Refresh every") {
                ChoiceRow(WIDGET_INTERVALS.map { it to "$it s" }, current.intervalSeconds, viewModel::setInterval)
                Text(
                    "Applies to all BatteryHealth widgets, only while the screen is on. Without a charger the " +
                        "battery is read every 15 s, so 5 s has no effect then.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private enum class PreviewSize(val label: String, val size: DpSize) {
    SMALL("2 × 1", DpSize(125.dp, 50.dp)),
    MEDIUM("4 × 1", DpSize(250.dp, 50.dp)),
    LARGE("4 × 2", DpSize(250.dp, 125.dp)),
}

/** Shows the real widget, so what crops here crops on the home screen. */
@Composable
private fun WidgetPreview(config: WidgetConfig, stats: LiveStats, size: DpSize) {
    val context = LocalContext.current
    val views by produceState<RemoteViews?>(null, config, stats, size) {
        value = BatteryWidget(WidgetSnapshot(stats, "12:00"))
            .compose(context, size = size, state = mutablePreferencesOf().apply { write(config) })
    }
    Box(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(16.dp))
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(::PreviewFrame, Modifier.size(size)) { frame ->
            frame.removeAllViews()
            views?.let { frame.addView(it.apply(context, frame)) }
        }
    }
}

/** A picture only: taps on it must not open the app. */
private class PreviewFrame(context: Context) : FrameLayout(context) {
    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = true
}
