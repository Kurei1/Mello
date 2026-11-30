package com.mealbooker.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.mealbooker.app.Constants
import com.mealbooker.app.actions.BookingPlanner
import com.mealbooker.app.data.pref.SecurePreferences

/**
 * Triggered automatically by WorkManager as soon as internet connectivity is restored
 * when a Pending Booking To-Do exists.
 * Respects `terminateAutoAssistant`:
 * - OFF -> auto-launches PROGRES to finish the To-Do.
 * - ON  -> sends a notification with [Book Now] instead of acting on its own.
 */
class NetworkRetryWorker(
    private val appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): Result {
        com.mealbooker.app.actions.MelloBrain.onEvent(
            appContext,
            com.mealbooker.app.actions.BrainEvent.NETWORK_RESTORED
        )
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "mealbooker_network_retry_todo"

        fun enqueueWhenConnected(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<NetworkRetryWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun showBookNowReminder(context: Context, lang: String, isNetworkBack: Boolean) {
            NotificationHelper.showBookNowReminder(context, lang, isNetworkBack)
        }

        fun showEnableInternetAlert(context: Context, lang: String) {
            NotificationHelper.showWaitingForInternetSilent(context, lang)
        }
    }
}
