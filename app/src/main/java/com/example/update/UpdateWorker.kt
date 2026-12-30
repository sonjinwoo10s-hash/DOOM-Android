package com.example.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class UpdateWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val repo = UpdateRepository(applicationContext)
        val outcome = repo.checkForUpdates(UpdateCheckTrigger.WORKER)
        return when (outcome.status) {
            UpdateCheckStatus.NO_INTERNET,
            UpdateCheckStatus.UPDATE_FAILED -> Result.retry()
            else -> Result.success()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "doom_ota_periodic_update_check"

        fun schedule(
            context: Context,
            intervalHours: Long = 12L,
            replaceExisting: Boolean = false
        ) {
            val wm = WorkManager.getInstance(context)
            if (intervalHours <= 0L) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            val safeHours = intervalHours.coerceAtLeast(12L)
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<UpdateWorker>(safeHours, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()

            wm.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                if (replaceExisting) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
