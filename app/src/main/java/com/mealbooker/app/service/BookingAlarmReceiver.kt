package com.mealbooker.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mealbooker.app.actions.BrainEvent
import com.mealbooker.app.actions.MelloBrain

/**
 * Thin broadcast router that forwards every system alarm & notification action directly
 * to the single unified [MelloBrain] entity so nothing fires independently.
 */
class BookingAlarmReceiver : BroadcastReceiver() {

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
        MelloBrain.onEvent(context, event, dismissedUrgentDates = dismissedDates)
    }
}
