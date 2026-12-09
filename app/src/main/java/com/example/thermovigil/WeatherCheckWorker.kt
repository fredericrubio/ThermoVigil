
package com.example.thermovigil

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.util.concurrent.TimeUnit
import retrofit2.HttpException

class WeatherCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            val settings = SettingsRepository(applicationContext).settings.first()

            if (!settings.monitoringEnabled) {
                Log.d(TAG, "Surveillance désactivée : vérification ignorée.")
                return Result.success()
            }

            if (settings.latitude == null || settings.longitude == null) {
                Log.d(TAG, "Aucune commune configurée : vérification ignorée.")
                return Result.success()
            }

            if (!settings.openMeteo && !settings.arome && !settings.arpege) {
                Log.w(TAG, "Aucune source météo intégrée n'est activée.")
                return Result.success()
            }

            val modelForecasts = WeatherSources.fetchForecasts(settings)
            val alerts = WeatherSources.consolidate(modelForecasts, settings.threshold)

            var sentCount = 0

            alerts.forEach { alert ->
                if (NotificationHelper.sendAlert(applicationContext, alert)) {
                    sentCount++
                }
            }

            Log.i(
                TAG,
                "Terminé : ${modelForecasts.size} prévision(s), " +
                        "${alerts.size} période(s), $sentCount notification(s) envoyée(s)."
            )

            Result.success()

        } catch (exception: MeteoFranceHttpException) {
            Log.e(TAG, "Erreur HTTP Météo-France ${exception.statusCode}", exception)
            when (exception.statusCode) {
                408 -> Result.retry()
                429 -> {
                    Log.w(TAG, "Quota Météo-France atteint : nouvelle tentative automatique désactivée.")
                    Result.failure()
                }
                in 500..599 -> Result.retry()
                else -> Result.failure()
            }

        } catch (exception: IOException) {
            Log.e(TAG, "Erreur réseau pendant la récupération météo.", exception)
            Result.retry()

        } catch (exception: HttpException) {
            Log.e(TAG, "Erreur HTTP pendant la récupération météo.", exception)
            if (exception.code() == 429 || exception.code() >= 500) {
                Result.retry()
            } else {
                Result.failure()
            }

        } catch (exception: Exception) {
            Log.e(TAG, "Erreur inattendue pendant la vérification météo.", exception)
            Result.failure()
        }
    }

    companion object {
        private const val TAG = "TV-WORKER"
    }
}

object WeatherWorkScheduler {

    private const val PERIODIC_WORK_NAME = "thermovigil_periodic_weather_check"
    private const val IMMEDIATE_WORK_NAME = "thermovigil_immediate_weather_check"

    private fun networkConstraints(): Constraints =
        Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

    fun enqueuePeriodic(context: Context) {
        val request =
            PeriodicWorkRequestBuilder<WeatherCheckWorker>(3, TimeUnit.HOURS)
                .setConstraints(networkConstraints())
                .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun runNow(context: Context) {
        val request =
            OneTimeWorkRequestBuilder<WeatherCheckWorker>()
                .setConstraints(networkConstraints())
                .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancel(context: Context) {
        val workManager = WorkManager.getInstance(context)
        workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
        workManager.cancelUniqueWork(IMMEDIATE_WORK_NAME)
    }
}
