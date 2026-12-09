
package com.example.thermovigil

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.util.Locale
import java.time.format.DateTimeFormatter

object NotificationHelper {

    private const val ALERT_CHANNEL_ID = "thermovigil_weather_alerts"
    private const val ALERT_CHANNEL_NAME = "Alertes météo"
    private const val MONITORING_CHANNEL_ID = "thermovigil_monitoring_status"
    private const val MONITORING_CHANNEL_NAME = "État de la surveillance"
    private const val PREFERENCES_NAME = "thermovigil_notifications"
    private const val MONITORING_NOTIFICATION_ID = 73001

    fun resetSentAlerts(context: Context) {
        context.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE
        ).edit().clear().apply()
    }

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            manager.createNotificationChannel(
                NotificationChannel(
                    ALERT_CHANNEL_ID,
                    ALERT_CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Alertes de température"
                }
            )

            manager.createNotificationChannel(
                NotificationChannel(
                    MONITORING_CHANNEL_ID,
                    MONITORING_CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Indique que la surveillance météo est activée"
                }
            )
        }
    }

    fun canSendNotifications(context: Context): Boolean {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) return false

        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun showMonitoringNotification(context: Context) {
        if (!canSendNotifications(context)) return

        createNotificationChannel(context)

        val launchIntent =
            context.packageManager.getLaunchIntentForPackage(context.packageName)

        val pendingIntent = launchIntent?.let {
            PendingIntent.getActivity(
                context,
                73001,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val notification = NotificationCompat.Builder(context, MONITORING_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_snowflake)
            .setContentTitle("ThermoVigil")
            .setContentText("Surveillance météo active")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (pendingIntent != null) setContentIntent(pendingIntent)
            }
            .build()

        try {
            NotificationManagerCompat.from(context)
                .notify(MONITORING_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // L'autorisation peut être retirée entre le contrôle et l'envoi.
        }
    }

    fun cancelMonitoringNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(MONITORING_NOTIFICATION_ID)
    }

    fun sendAlert(context: Context, alert: ConsolidatedWeatherAlert): Boolean {

        val alertDate = alert.date.format(
            DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.FRANCE)
        )

        if (!alert.alertRequired || !canSendNotifications(context)) return false

        val preferences = context.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE
        )

        val alertKey = "${alert.date}_${alert.type.name}"

        if (preferences.getBoolean(alertKey, false)) return false

        createNotificationChannel(context)

        val notificationTitle = when (alert.type) {
            WeatherPeriodType.DAY -> "ThermoVigil – jour – $alertDate"

            WeatherPeriodType.NIGHT -> {
                val nextDate = alert.date.plusDays(1)

                val dateFormatter = DateTimeFormatter.ofPattern(
                    "d MMMM",
                    Locale.FRANCE
                )

                val startLabel = alert.date.format(dateFormatter)
                val endLabel = nextDate.format(dateFormatter)

                val endLabelWithYear = if (alert.date.year != nextDate.year) {
                    "$endLabel ${nextDate.year}"
                } else {
                    endLabel
                }

                "ThermoVigil – Nuit du $startLabel au $endLabelWithYear"
            }
        }

        val modelLines = alert.temperaturesByModel.entries
            .sortedBy { it.key.name }
            .joinToString("\n") { (model, temperature) ->
                "${model.displayName()} : ${
                    String.format(Locale.FRANCE, "%.1f °C", temperature)
                }"
            }

        val minimum = alert.temperaturesByModel.values.minOrNull()

        val minimumText = minimum?.let {
            String.format(Locale.FRANCE, "%.1f °C", it)
        } ?: "indisponible"

        val details = buildString {
            append(modelLines)
            append("\nSeuil d'alerte : ${alert.thresholdC.toInt()} °C")
        }

        val launchIntent =
            context.packageManager.getLaunchIntentForPackage(context.packageName)

        val pendingIntent = launchIntent?.let {
            PendingIntent.getActivity(
                context,
                alertKey.hashCode(),
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val notification = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_snowflake)
            .setContentTitle(notificationTitle)
            .setContentText("Température minimale : $minimumText")
            .setStyle(NotificationCompat.BigTextStyle().bigText(details))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .apply {
                if (pendingIntent != null) setContentIntent(pendingIntent)
            }
            .build()

        return try {
            NotificationManagerCompat.from(context)
                .notify(alertKey.hashCode(), notification)

            preferences.edit().putBoolean(alertKey, true).apply()
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun WeatherModel.displayName(): String = when (this) {
        WeatherModel.OPEN_METEO -> "Open-Meteo"
        WeatherModel.AROME -> "AROME"
        WeatherModel.ARPEGE -> "ARPEGE"
        WeatherModel.ECMWF -> "ECMWF"
    }
}
