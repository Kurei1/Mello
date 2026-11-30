package com.mealbooker.app.service

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mealbooker.app.data.update.MelloUpdateManager
import java.util.concurrent.TimeUnit

/**
 * Lightweight background worker that checks GitHub notifications & scrolled phrases
 * even when Mello is completely closed:
 * - If >= 1 new notification is fetched -> backs off to checking every 5 hours.
 * - If no new notification is fetched   -> checks again in 30 minutes.
 */
class RemoteNotifSyncWorker(
    private val appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        MelloUpdateManager.fetchScrolledPhrases(appContext)
        val foundNew = MelloUpdateManager.fetchRemoteNotifications(appContext)
        val nextDelayMinutes = if (foundNew) 5L * 60L else 30L
        scheduleNext(appContext, nextDelayMinutes, replace = true)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "mello_remote_notif_sync"

        fun ensureScheduled(context: Context) {
            scheduleNext(context, delayMinutes = 30L, replace = false)
        }

        fun scheduleNext(context: Context, delayMinutes: Long, replace: Boolean) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<RemoteNotifSyncWorker>()
                .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}
