package com.mealbooker.app.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mealbooker.app.actions.BookingBatch
import com.mealbooker.app.actions.MealKind
import com.mealbooker.app.data.db.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MismatchActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_RESTORE_OLD = "com.mealbooker.app.ACTION_RESTORE_OLD_RESTAURANT"
        const val ACTION_KEEP_NEW = "com.mealbooker.app.ACTION_KEEP_NEW_RESTAURANT"

        const val EXTRA_NOTIF_ID = "notif_id"
        const val EXTRA_TARGET_DATE = "target_date"
        const val EXTRA_MEAL_TYPE = "meal_type"
        const val EXTRA_DATE_ISO = "date_iso"
        const val EXTRA_DAY_OF_MONTH = "day_of_month"
        const val EXTRA_DAY_OF_WEEK = "day_of_week"
        const val EXTRA_MEAL_CODE = "meal_code"
        const val EXTRA_OLD_RESTAURANT = "old_restaurant"
        const val EXTRA_NEW_RESTAURANT = "new_restaurant"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, -1)
        if (notifId > 0) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notifId)
        }

        when (intent.action) {
            ACTION_RESTORE_OLD -> {
                val dateIso = intent.getStringExtra(EXTRA_DATE_ISO) ?: return
                val dom = intent.getIntExtra(EXTRA_DAY_OF_MONTH, -1)
                val dow = intent.getIntExtra(EXTRA_DAY_OF_WEEK, -1)
                val mealCode = intent.getStringExtra(EXTRA_MEAL_CODE) ?: return
                val oldRestaurant = intent.getStringExtra(EXTRA_OLD_RESTAURANT) ?: return
                if (dateIso.isBlank() || dom <= 0 || dow <= 0 || oldRestaurant.isBlank()) return

                val meal = MealKind.entries.firstOrNull { it.code == mealCode } ?: return
                val batch = BookingBatch(
                    targetDatesIso = listOf(dateIso),
                    dayNumbers = listOf(dom),
                    dayOfWeeks = listOf(dow),
                    meal = meal,
                    restaurant = oldRestaurant
                )
                BookingScheduler.triggerSingleMealBooking(context, batch)
            }
            ACTION_KEEP_NEW -> {
                val targetDate = intent.getStringExtra(EXTRA_TARGET_DATE) ?: return
                val mealType = intent.getStringExtra(EXTRA_MEAL_TYPE) ?: return
                val newRestaurant = intent.getStringExtra(EXTRA_NEW_RESTAURANT) ?: return
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        AppDatabase.getDatabase(context).mealDao()
                            .updateMirroredTicketRestaurant(targetDate, mealType, newRestaurant)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
