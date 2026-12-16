package com.mealbooker.app.actions

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import com.mealbooker.app.AlarmActivity
import com.mealbooker.app.Constants
import com.mealbooker.app.data.db.AppDatabase
import com.mealbooker.app.data.pref.SecurePreferences
import com.mealbooker.app.service.AutomationDispatcher
import com.mealbooker.app.service.BookingScheduler
import com.mealbooker.app.service.NetworkRetryWorker
import com.mealbooker.app.service.NotificationHelper
import com.mealbooker.app.service.ProgresAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

enum class BrainEvent {
    BOOT_COMPLETED,
    PRE_BOOKING_WARNING,
    DELAY_BOOKING_5M,
    SCHEDULED_BOOKING,
    RETRY_BEFORE_MIDNIGHT,
    SMART_RECHECK,
    REMINDER_START,
    REMINDER_REPEAT,
    DAY_ALARM,
    PRE_MIDNIGHT_CHECK,
    TOMORROW_MEALS_SUMMARY,
    BREAK_ENDED,
    NETWORK_RESTORED,
    MANUAL_BOOK_NOW,
    USER_DISMISSED_REMINDER
}

/**
 * Single Unified Brain for Mello.
 *
 * Every scheduled alarm, reminder tick, retry, network-restored callback, and user action
 * funnels through [MelloBrain.onEvent]. Nothing in the app decides to send a notification
 * or launch PROGRES independently anymore:
 *
 * 1. Reads ONE live snapshot (today's worker-day status, active DaySchedules vs confirmed
 *    History tickets, urgent missing days, lockscreen state, internet state, active session).
 * 2. Enforces ONE global anti-spam cooldown (45 min between non-critical reminders) so
 *    multiple alarms can NEVER double-notify the user.
 * 3. Immediately silences & cancels stale reminders the moment all active days' tickets exist
 *    or while a booking session is actively running.
 */
object MelloBrain {
    private const val TAG = "MelloBrain"
    private const val PREFS_BRAIN = "mello_unified_brain_state"
    private const val KEY_LAST_ALERT_MS = "last_alert_ms"
    private const val KEY_LAST_ALERT_SIG = "last_alert_sig"
    private const val GLOBAL_ALERT_COOLDOWN_MS = 45L * 60L * 1000L

    private data class BrainSnapshot(
        val prefs: SecurePreferences,
        val todayWorkerConfig: SecurePreferences.DaySchedulerConfig,
        val alertConfig: SecurePreferences.DaySchedulerConfig,
        val isTodayWorkerDay: Boolean,
        val isAutoAssistantAllowed: Boolean,
        val isBookingRunning: Boolean,
        val hasInternet: Boolean,
        val isPhoneLocked: Boolean,
        val eval: AlertEvaluation,
        val hasMissingMeals: Boolean
    )

    fun onEvent(
        context: Context,
        event: BrainEvent,
        dismissedUrgentDates: List<String>? = null
    ) {
        runBlocking(Dispatchers.IO) {
            onEventSuspend(context, event, dismissedUrgentDates)
        }
    }

    suspend fun onEventSuspend(
        context: Context,
        event: BrainEvent,
        dismissedUrgentDates: List<String>? = null
    ): Unit = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        Log.d(TAG, "Brain received event: $event")

        when (event) {
            BrainEvent.BOOT_COMPLETED -> {
                val bootPrefs = SecurePreferences(appCtx)
                if (bootPrefs.breakUntilDateIso.isNotBlank() && !bootPrefs.isOnBreak()) {
                    handleBreakEnded(appCtx, bootPrefs)
                } else {
                    BookingScheduler.scheduleDailyBooking(appCtx)
                }
                com.mealbooker.app.service.RemoteNotifSyncWorker.ensureScheduled(appCtx)
                return@withContext
            }

            BrainEvent.BREAK_ENDED -> {
                val breakPrefs = SecurePreferences(appCtx)
                handleBreakEnded(appCtx, breakPrefs)
                return@withContext
            }

            BrainEvent.USER_DISMISSED_REMINDER -> {
                UserHabitLearner.recordMissed(appCtx)
                val dates = dismissedUrgentDates
                    ?: BookingAlertEvaluator.evaluate(appCtx).urgentDateIsos
                BookingAlertEvaluator.markDatesSettled(appCtx, dates)
                BookingPlanner.clearPendingTodo(appCtx)
                BookingScheduler.cancelRecheckLoop(appCtx)
                cancelPendingAlertNotifications(appCtx)
                return@withContext
            }

            BrainEvent.DELAY_BOOKING_5M -> {
                UserHabitLearner.recordMissed(appCtx)
                BookingScheduler.delayBookingBy5Minutes(appCtx)
                val prefs = SecurePreferences(appCtx)
                NotificationHelper.showPreBookingWarning(appCtx, prefs.appLanguage, isDelayed = true)
                return@withContext
            }

            BrainEvent.MANUAL_BOOK_NOW -> {
                UserHabitLearner.recordAnswered(appCtx)
                cancelPendingAlertNotifications(appCtx)
                BookingScheduler.triggerNow(appCtx, isManual = true)
                return@withContext
            }

            BrainEvent.TOMORROW_MEALS_SUMMARY -> {
                val prefs = SecurePreferences(appCtx)
                if (prefs.notifyTomorrowSummary) {
                    val lines = buildTomorrowBookedMealLinesSuspend(appCtx, prefs.appLanguage)
                    if (lines.isNotEmpty()) {
                        NotificationHelper.showTomorrowMealsSummary(appCtx, prefs.appLanguage, lines)
                    }
                }
                BookingScheduler.scheduleDailyBooking(appCtx)
                return@withContext
            }

            else -> Unit
        }

        val currentPrefs = SecurePreferences(appCtx)
        if (currentPrefs.isOnBreak()) {
            Log.d(TAG, "Ignoring $event while Take a Break is active until ${currentPrefs.breakUntilDateIso}")
            return@withContext
        }

        val snap = captureSnapshotSuspend(appCtx)

        // Global Rule 1: If Mello is already actively booking right now, stay 100% quiet!
        if (snap.isBookingRunning) {
            Log.d(TAG, "Ignoring $event because a booking session is already running")
            return@withContext
        }

        // Global Rule 2: If all active days' meals are already confirmed in History, go to sleep!
        if (!snap.hasMissingMeals) {
            onAllTicketsConfirmed(appCtx)
            if (event in setOf(BrainEvent.SCHEDULED_BOOKING, BrainEvent.REMINDER_START, BrainEvent.DAY_ALARM)) {
                BookingScheduler.scheduleDailyBooking(appCtx)
            }
            return@withContext
        }

        when (event) {
            BrainEvent.PRE_BOOKING_WARNING -> {
                if (snap.isTodayWorkerDay && snap.isAutoAssistantAllowed) {
                    NotificationHelper.showPreBookingWarning(appCtx, snap.prefs.appLanguage, isDelayed = false)
                }
            }

            BrainEvent.SCHEDULED_BOOKING,
            BrainEvent.RETRY_BEFORE_MIDNIGHT,
            BrainEvent.NETWORK_RESTORED -> {
                handleAutoBookAttempt(appCtx, snap, event)
            }

            BrainEvent.SMART_RECHECK,
            BrainEvent.REMINDER_START,
            BrainEvent.REMINDER_REPEAT -> {
                handleTicketAuditReminder(appCtx, snap, event)
            }

            BrainEvent.DAY_ALARM -> {
                if (snap.alertConfig.alarmEnabled && snap.eval.shouldNotifyOrAlarm) {
                    launchUrgentAlarmOrFallback(appCtx, snap)
                } else {
                    BookingPlanner.clearPendingTodo(appCtx)
                }
                BookingScheduler.scheduleDailyBooking(appCtx)
            }

            BrainEvent.PRE_MIDNIGHT_CHECK -> {
                if (snap.eval.shouldNotifyOrAlarm) {
                    val summary = snap.eval.formatUrgentSummary(snap.prefs.appLanguage)
                    if (snap.alertConfig.reminderEnabled) {
                        sendUnifiedReminder(
                            context = appCtx,
                            snap = snap,
                            isNetworkBack = false,
                            forceBypassCooldown = true
                        )
                    }
                    if (snap.alertConfig.alarmEnabled) {
                        launchUrgentAlarmOrFallback(appCtx, snap, summaryOverride = summary)
                    }
                } else {
                    cancelPendingAlertNotifications(appCtx)
                }
            }

            else -> Unit
        }
    }

    private suspend fun handleBreakEnded(context: Context, prefs: SecurePreferences) {
        prefs.clearBreak()
        BookingScheduler.scheduleDailyBooking(context)

        val lang = prefs.appLanguage
        val now = Calendar.getInstance()
        val todayCfg = BookingScheduler.getEffectiveConfigForDate(prefs, now)
        val eval = BookingAlertEvaluator.evaluate(context)

        if (todayCfg != null) {
            val workerStart = (now.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, todayCfg.startHour)
                set(Calendar.MINUTE, todayCfg.startMinute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (workerStart.after(now)) {
                val hhmm = String.format(Locale.US, "%02d:%02d", todayCfg.startHour, todayCfg.startMinute)
                val body = when (lang) {
                    "fr" -> "Votre pause est terminée. La réservation automatique du jour démarrera à $hhmm."
                    "en" -> "Your break has ended. Today's auto-booking will run at $hhmm."
                    else -> "انتهت فترة الاستراحة! سيبدأ الحجز التلقائي اليوم على الساعة $hhmm."
                }
                NotificationHelper.showWelcomeBackNotification(context, lang, body)
                return
            }
        }

        val welcomeBody = when {
            todayCfg != null -> when (lang) {
                "fr" -> "Votre pause est terminée et Mello est prêt pour vos prochaines réservations."
                "en" -> "Your break has ended and Mello is back on duty for your upcoming bookings."
                else -> "انتهت فترة الاستراحة وعاد ميلو للعمل على حجوزاتك القادمة."
            }
            else -> when (lang) {
                "fr" -> "Votre pause est terminée. Mello attend maintenant votre prochain jour de travail."
                "en" -> "Your break has ended. Mello is back and waiting for your next scheduled working day."
                else -> "انتهت فترة الاستراحة. ميلو عاد للعمل وبانتظار يوم العمل القادم."
            }
        }
        NotificationHelper.showWelcomeBackNotification(context, lang, welcomeBody)

        if (eval.shouldNotifyOrAlarm) {
            NotificationHelper.showBookNowReminder(
                context = context,
                lang = lang,
                isNetworkBack = false,
                urgentSummary = eval.formatUrgentSummary(lang),
                urgentDateIsos = eval.urgentDateIsos
            )
        }
    }

    /**
     * Called by [ProgresAccessibilityService] the moment all tickets are verified & mirrored.
     * Clears stale alert notifications and puts the recheck loop to sleep.
     */
    fun onBookingSessionSuccess(context: Context) {
        val appCtx = context.applicationContext
        BookingPlanner.clearPendingTodo(appCtx)
        cancelPendingAlertNotifications(appCtx)
        BookingScheduler.sleepUntilPreMidnightCheck(appCtx)
    }

    private fun onAllTicketsConfirmed(context: Context) {
        BookingPlanner.clearPendingTodo(context)
        cancelPendingAlertNotifications(context)
        BookingScheduler.sleepUntilPreMidnightCheck(context)
    }

    private fun handleAutoBookAttempt(context: Context, snap: BrainSnapshot, event: BrainEvent) {
        // Strict Worker Day Guard: never auto-launch PROGRES on a non-worker day!
        if (!snap.isTodayWorkerDay) {
            BookingPlanner.clearPendingTodo(context)
            BookingScheduler.cancelRecheckLoop(context)
            if (event == BrainEvent.SCHEDULED_BOOKING) {
                BookingScheduler.scheduleDailyBooking(context)
            }
            return
        }

        if (event == BrainEvent.NETWORK_RESTORED && !BookingPlanner.hasPendingTodo(context)) {
            return
        }

        // Start 30-min audit recheck loop until all tickets are verified
        BookingScheduler.scheduleRecheckIn30Min(context)

        // If user turned off auto-assistant, act purely as a smart notifier when urgent
        if (!snap.isAutoAssistantAllowed) {
            if (snap.eval.shouldNotifyOrAlarm) {
                BookingPlanner.savePendingTodo(context, "terminated_reminder")
                if (snap.alertConfig.reminderEnabled) {
                    sendUnifiedReminder(
                        context = context,
                        snap = snap,
                        isNetworkBack = (event == BrainEvent.NETWORK_RESTORED),
                        forceBypassCooldown = (event == BrainEvent.SCHEDULED_BOOKING)
                    )
                }
            }
            if (event == BrainEvent.SCHEDULED_BOOKING) {
                BookingScheduler.scheduleDailyBooking(context)
            }
            return
        }

        // Check internet before launching PROGRES
        if (!snap.hasInternet) {
            UserHabitLearner.recordMissed(context)
            BookingPlanner.savePendingTodo(context, "offline_at_scheduled_time")
            NetworkRetryWorker.enqueueWhenConnected(context)
            BookingScheduler.scheduleRetryAfterGap(context)
            if (snap.todayWorkerConfig.reminderEnabled && BookingPlanner.isGettingLate() && canSendAlert(context, "offline", force = false)) {
                NetworkRetryWorker.showEnableInternetAlert(context, snap.prefs.appLanguage)
                markAlertSent(context, "offline")
            }
            if (event == BrainEvent.SCHEDULED_BOOKING) {
                BookingScheduler.scheduleDailyBooking(context)
            }
            return
        }

        // Check if phone screen is locked
        if (snap.isPhoneLocked) {
            UserHabitLearner.recordMissed(context)
            BookingPlanner.savePendingTodo(context, "phone_locked")
            BookingScheduler.scheduleRetryAfterGap(context)
            if (canSendAlert(context, "locked", force = (event == BrainEvent.SCHEDULED_BOOKING))) {
                NotificationHelper.showPhoneLockedReminder(context, snap.prefs.appLanguage)
                markAlertSent(context, "locked")
            }
            if (event == BrainEvent.SCHEDULED_BOOKING) {
                BookingScheduler.scheduleDailyBooking(context)
            }
            return
        }

        // All clear: online, unlocked, worker day, and missing tickets -> launch PROGRES!
        cancelPendingAlertNotifications(context)
        BookingScheduler.triggerNow(context)
        if (event == BrainEvent.SCHEDULED_BOOKING) {
            BookingScheduler.scheduleDailyBooking(context)
        }
    }

    private fun handleTicketAuditReminder(context: Context, snap: BrainSnapshot, event: BrainEvent) {
        if (!snap.eval.shouldNotifyOrAlarm) {
            // No urgent missing tickets (e.g. a future worker day will handle it, or user dismissed it)
            BookingPlanner.clearPendingTodo(context)
            if (event == BrainEvent.SMART_RECHECK) {
                BookingScheduler.sleepUntilPreMidnightCheck(context)
            }
            if (event == BrainEvent.REMINDER_START) {
                BookingScheduler.scheduleDailyBooking(context)
            }
            return
        }

        if (snap.alertConfig.reminderEnabled) {
            if (event == BrainEvent.REMINDER_START) {
                snap.prefs.reminderRepeatsUsedToday = 0
            }
            val shouldSend = when (event) {
                BrainEvent.SMART_RECHECK -> UserHabitLearner.shouldNotifyOnRecheck(context)
                else -> true
            }
            if (shouldSend) {
                val sent = sendUnifiedReminder(
                    context = context,
                    snap = snap,
                    isNetworkBack = false,
                    forceBypassCooldown = (event == BrainEvent.REMINDER_START)
                )
                if (sent && event == BrainEvent.SMART_RECHECK) {
                    UserHabitLearner.markRecheckNotifSent(context)
                }
            }
            if (event == BrainEvent.REMINDER_START || event == BrainEvent.REMINDER_REPEAT) {
                BookingScheduler.scheduleNextReminder(context)
            }
        }

        if (event == BrainEvent.SMART_RECHECK) {
            BookingScheduler.scheduleRecheckIn30Min(context)
        } else if (event == BrainEvent.REMINDER_START) {
            BookingScheduler.scheduleDailyBooking(context)
        }
    }

    private fun sendUnifiedReminder(
        context: Context,
        snap: BrainSnapshot,
        isNetworkBack: Boolean,
        forceBypassCooldown: Boolean
    ): Boolean {
        val sig = snap.eval.urgentDateIsos.joinToString(",")
        if (!canSendAlert(context, sig, forceBypassCooldown)) {
            Log.d(TAG, "Anti-spam cooldown active; suppressing duplicate reminder for [$sig]")
            return false
        }
        NotificationHelper.showBookNowReminder(
            context = context,
            lang = snap.prefs.appLanguage,
            isNetworkBack = isNetworkBack,
            urgentSummary = snap.eval.formatUrgentSummary(snap.prefs.appLanguage),
            urgentDateIsos = snap.eval.urgentDateIsos
        )
        markAlertSent(context, sig)
        return true
    }

    private fun launchUrgentAlarmOrFallback(
        context: Context,
        snap: BrainSnapshot,
        summaryOverride: String? = null
    ) {
        val summary = summaryOverride ?: snap.eval.formatUrgentSummary(snap.prefs.appLanguage)
        try {
            context.startActivity(
                AlarmActivity.createIntent(
                    context = context,
                    isTest = false,
                    urgentSummary = summary,
                    urgentDateIsos = snap.eval.urgentDateIsos
                )
            )
        } catch (_: Exception) {
            sendUnifiedReminder(context, snap, isNetworkBack = false, forceBypassCooldown = true)
        }
    }

    private fun canSendAlert(context: Context, signature: String, force: Boolean): Boolean {
        if (force) return true
        val sp = context.getSharedPreferences(PREFS_BRAIN, Context.MODE_PRIVATE)
        val lastMs = sp.getLong(KEY_LAST_ALERT_MS, 0L)
        val lastSig = sp.getString(KEY_LAST_ALERT_SIG, "") ?: ""
        val elapsed = System.currentTimeMillis() - lastMs
        if (elapsed >= GLOBAL_ALERT_COOLDOWN_MS) return true
        // Allow immediately only if the urgent set actually changed AND at least 10 min passed
        return signature != lastSig && elapsed >= 10L * 60L * 1000L
    }

    private fun markAlertSent(context: Context, signature: String) {
        context.getSharedPreferences(PREFS_BRAIN, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_ALERT_MS, System.currentTimeMillis())
            .putString(KEY_LAST_ALERT_SIG, signature)
            .apply()
    }

    fun cancelPendingAlertNotifications(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(Constants.NOTIFICATION_ID_STATUS + 1) // Book Now reminder
        nm.cancel(Constants.NOTIFICATION_ID_STATUS + 2) // Phone locked
        nm.cancel(Constants.NOTIFICATION_ID_STATUS + 4) // Waiting for internet
        nm.cancel(Constants.NOTIFICATION_ID_STATUS + 5) // Pre-booking warning
    }

    private suspend fun captureSnapshotSuspend(context: Context): BrainSnapshot {
        val prefs = SecurePreferences(context)
        val todayWorkerConfig = BookingScheduler.getTodayEffectiveConfig(prefs)
        val alertConfig = BookingScheduler.getTodayAlertConfig(prefs)
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isLocked = km?.isKeyguardLocked == true
        val eval = BookingAlertEvaluator.evaluate(context)
        val hasMissing = eval.bookableDays.any { it.pendingMeals.isNotEmpty() }
        val isRunning = AutomationDispatcher.isBookingInProgress() ||
            (ProgresAccessibilityService.instance?.hasActiveBookingSession() == true)

        return BrainSnapshot(
            prefs = prefs,
            todayWorkerConfig = todayWorkerConfig,
            alertConfig = alertConfig,
            isTodayWorkerDay = todayWorkerConfig.enabled,
            isAutoAssistantAllowed = !prefs.terminateAutoAssistant,
            isBookingRunning = isRunning,
            hasInternet = BookingPlanner.hasInternet(context),
            isPhoneLocked = isLocked,
            eval = eval,
            hasMissingMeals = hasMissing
        )
    }

    private suspend fun buildTomorrowBookedMealLinesSuspend(context: Context, lang: String): List<String> = withContext(Dispatchers.IO) {
        try {
            val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
            val dateIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
            val dom = cal.get(Calendar.DAY_OF_MONTH)
            val month1Based = cal.get(Calendar.MONTH) + 1
            val sevenDaysAgo = System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L

            val logs = AppDatabase.getDatabase(context)
                .mealDao()
                .getSuccessfulLogsSince(sevenDaysAgo)
                .filter { BookingPlanner.ticketMatchesDate(it.targetDate, dateIso, dom, month1Based) }

            val byMeal = linkedMapOf<MealKind, String>()
            for (log in logs) {
                val mt = log.mealType.lowercase(Locale.US)
                val kind = when {
                    mt.contains("breakfast") || log.mealType.contains("فطور") || mt.contains("petit") -> MealKind.BREAKFAST
                    mt.contains("dinner") || log.mealType.contains("عشاء") || mt.contains("dîner") -> MealKind.DINNER
                    mt.contains("lunch") || log.mealType.contains("غداء") || mt.contains("déjeuner") -> MealKind.LUNCH
                    else -> null
                } ?: continue
                if (kind !in byMeal) {
                    byMeal[kind] = log.restaurant.ifBlank {
                        when (lang) {
                            "fr" -> "Restaurant universitaire"
                            "en" -> "University Restaurant"
                            else -> "المطعم الجامعي"
                        }
                    }
                }
            }

            listOf(MealKind.BREAKFAST, MealKind.LUNCH, MealKind.DINNER).mapNotNull { kind ->
                val rest = byMeal[kind] ?: return@mapNotNull null
                val label = when (lang) {
                    "fr" -> when (kind) {
                        MealKind.BREAKFAST -> "Petit-déjeuner"
                        MealKind.LUNCH -> "Déjeuner"
                        MealKind.DINNER -> "Dîner"
                    }
                    "en" -> when (kind) {
                        MealKind.BREAKFAST -> "Breakfast"
                        MealKind.LUNCH -> "Lunch"
                        MealKind.DINNER -> "Dinner"
                    }
                    else -> kind.arText
                }
                "• $label — $rest"
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
