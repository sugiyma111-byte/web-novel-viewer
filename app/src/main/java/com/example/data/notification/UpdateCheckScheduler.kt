package com.example.data.notification

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

object UpdateCheckScheduler {
    const val PERIODIC_WORK_NAME = "web_novel_periodic_update_check"

    fun syncSchedule(context: Context, settings: UpdateNotificationSettings) {
        val appContext = context.applicationContext
        runCatching {
            val workManager = WorkManager.getInstance(appContext)
            if (!settings.isEnabled) {
                workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
                return@runCatching
            }

            val intervalHours = settings.intervalHours.coerceIn(1, 24).toLong()
            val networkType = if (settings.wifiOnly) {
                NetworkType.UNMETERED
            } else {
                NetworkType.CONNECTED
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .build()

            val request = PeriodicWorkRequestBuilder<NovelUpdateWorker>(
                intervalHours,
                TimeUnit.HOURS
            )
                .setConstraints(constraints)
                .build()

            workManager.enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
