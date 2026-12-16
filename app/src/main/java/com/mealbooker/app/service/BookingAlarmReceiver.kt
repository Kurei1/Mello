package com.mealbooker.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.mealbooker.app.actions.BrainEvent
import com.mealbooker.app.actions.MelloBrain
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Thin broadcast router that forwards every system alarm & notification action directly
 * to the single unified [MelloBrain] entity so nothing fires independently.
 */
class BookingAlarmReceiver : BroadcastReceiver() {

    private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val event = when (action) {
            Intent.ACTION_BOOT_COMPLETED -> BrainEvent.BOOT_COMPLETED
            BookingScheduler.ACTION_DISMISS_REMINDER -> BrainEvent.USER_DISMISSED_REMINDER
            BookingScheduler.ACTION_PRE_BOOKING_WARNING -> BrainEvent.PRE_BOOKING_WARNING
            BookingScheduler.ACTION_DELAY_BOOKING_5M -> BrainEvent.DELAY_BOOKING_5M
            BookingScheduler.ACTION_BOOK_NOW -> BrainEvent.MANUAL_BOOK_NOW
            BookingScheduler.ACTION_SMART_RECHECK -> BrainEvent.SMART_RECHECK
            BookingScheduler.ACTION_TOMORROW_MEALS_SUMMARY -> BrainEvent.TOMORROW_MEALS_SUMMARY
            BookingScheduler.ACTION_BREAK_ENDED -> BrainEvent.BREAK_ENDED
            BookingScheduler.ACTION_PRE_MIDNIGHT_CHECK -> BrainEvent.PRE_MIDNIGHT_CHECK
            BookingScheduler.ACTION_REMINDER_START -> BrainEvent.REMINDER_START
            BookingScheduler.ACTION_REMINDER_REPEAT -> BrainEvent.REMINDER_REPEAT
            BookingScheduler.ACTION_DAY_ALARM -> BrainEvent.DAY_ALARM
            BookingScheduler.ACTION_RETRY_BEFORE_MIDNIGHT -> BrainEvent.RETRY_BEFORE_MIDNIGHT
            BookingScheduler.ACTION_SCHEDULED_BOOKING -> BrainEvent.SCHEDULED_BOOKING
            else -> BrainEvent.SCHEDULED_BOOKING
        }

        val dismissedDates = if (event == BrainEvent.USER_DISMISSED_REMINDER) {
            intent.getStringArrayListExtra(BookingScheduler.EXTRA_URGENT_DATES)
        } else {
            null
        }
        val appCtx = context.applicationContext
        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                withTimeoutOrNull(8_500L) {
                    MelloBrain.onEventSuspend(appCtx, event, dismissedUrgentDates = dismissedDates)
                }
            } catch (e: Exception) {
                Log.e("BookingAlarmReceiver", "Failed handling broadcast event $event", e)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
