package com.batteryhealth.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import com.batteryhealth.R
import com.batteryhealth.domain.health.LiveStats
import com.batteryhealth.ui.MainActivity

object MonitorNotification {
    const val ID = 1
    private const val RESTART_ID = 2
    private const val CHANNEL_MONITOR = "monitor"
    private const val CHANNEL_ALERTS = "alerts"

    fun createChannels(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(
                    CHANNEL_MONITOR, context.getString(R.string.channel_monitor), NotificationManager.IMPORTANCE_LOW,
                ).apply { setShowBadge(false) },
                NotificationChannel(
                    CHANNEL_ALERTS, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_DEFAULT,
                ),
            ),
        )
    }

    fun build(context: Context, config: NotificationConfig, stats: LiveStats?): Notification =
        NotificationCompat.Builder(context, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_battery)
            .setContentIntent(openApp(context))
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(collapsedView(context, collapsedContent(config, stats)))
            .setCustomBigContentView(expandedView(context, expandedContent(config, stats)))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    /** Shown when the system refuses to start the service in the background; opening the app restarts it. */
    fun showRestartPrompt(context: Context) {
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_battery)
            .setContentTitle(context.getString(R.string.restart_title))
            .setContentText(context.getString(R.string.restart_text))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(RESTART_ID, notification)
    }

    fun cancelRestartPrompt(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(RESTART_ID)
    }

    private fun collapsedView(context: Context, content: NotificationContent) =
        RemoteViews(context.packageName, R.layout.notification_collapsed).apply {
            setTextViewText(R.id.header, content.header)
            setTextViewText(R.id.line1, content.lines.first())
        }

    private fun expandedView(context: Context, content: NotificationContent) =
        RemoteViews(context.packageName, R.layout.notification_expanded).apply {
            setTextViewText(R.id.header, content.header)
            listOf(R.id.line1, R.id.line2, R.id.line3).forEachIndexed { i, id ->
                val line = content.lines.getOrNull(i)
                setTextViewText(id, line)
                setViewVisibility(id, if (line == null) View.GONE else View.VISIBLE)
            }
        }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )
}
