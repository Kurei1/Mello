package com.mealbooker.app

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.mealbooker.app.actions.BookingBatch
import com.mealbooker.app.actions.MealKind
import com.mealbooker.app.actions.UserHabitLearner
import com.mealbooker.app.service.BookingScheduler
import com.mealbooker.app.service.MismatchActionReceiver
import com.mealbooker.app.service.ProgresAccessibilityService

/**
 * Zero-UI translucent trampoline Activity launched by notification action buttons
 * ([Book Now], [Start Now], [Retry Now], [Yes, Restore Old]).
 *
 * Why an Activity instead of BroadcastReceiver:
 * 1. Android 12+ automatically collapses the notification shade on PendingIntent.getActivity(),
 *    preventing SystemUI from covering PROGRES or blocking gesture dispatch on the 2FA screen.
 * 2. Grants full foreground Activity launch privileges (exempt from Android 14/15 BAL blocks)
 *    so launching PROGRES behaves 100% identically to clicking "Book Now" inside Mello.
 */
class NotificationActionActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleActionIntent(intent)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleActionIntent(intent)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun handleActionIntent(intent: Intent?) {
        val action = intent?.action ?: return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

        // Ensure notification shade is collapsed via AccessibilityService as extra insurance
        ProgresAccessibilityService.instance?.dismissNotificationShadeIfNeeded()

        when (action) {
            BookingScheduler.ACTION_BOOK_NOW -> {
                UserHabitLearner.recordAnswered(applicationContext)
                nm?.cancel(Constants.NOTIFICATION_ID_STATUS + 5)
                nm?.cancel(Constants.NOTIFICATION_ID_STATUS + 4)
                nm?.cancel(Constants.NOTIFICATION_ID_STATUS + 2)
                nm?.cancel(Constants.NOTIFICATION_ID_STATUS + 1)
                BookingScheduler.triggerNow(this, isManual = true)
            }

            MismatchActionReceiver.ACTION_RESTORE_OLD -> {
                val notifId = intent.getIntExtra(MismatchActionReceiver.EXTRA_NOTIF_ID, -1)
                if (notifId > 0) nm?.cancel(notifId)

                val dateIso = intent.getStringExtra(MismatchActionReceiver.EXTRA_DATE_ISO) ?: return
                val dom = intent.getIntExtra(MismatchActionReceiver.EXTRA_DAY_OF_MONTH, -1)
                val dow = intent.getIntExtra(MismatchActionReceiver.EXTRA_DAY_OF_WEEK, -1)
                val mealCode = intent.getStringExtra(MismatchActionReceiver.EXTRA_MEAL_CODE) ?: return
                val oldRestaurant = intent.getStringExtra(MismatchActionReceiver.EXTRA_OLD_RESTAURANT) ?: return
                if (dateIso.isBlank() || dom <= 0 || dow <= 0 || oldRestaurant.isBlank()) return

                val meal = MealKind.entries.firstOrNull { it.code == mealCode } ?: return
                val batch = BookingBatch(
                    targetDatesIso = listOf(dateIso),
                    dayNumbers = listOf(dom),
                    dayOfWeeks = listOf(dow),
                    meal = meal,
                    restaurant = oldRestaurant
                )
                BookingScheduler.triggerSingleMealBooking(this, batch)
            }
        }
    }
}
