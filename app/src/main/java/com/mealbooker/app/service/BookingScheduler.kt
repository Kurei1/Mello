package com.mealbooker.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.mealbooker.app.data.pref.SecurePreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

object BookingScheduler {
    private const val REQUEST_CODE_ALARM = 2001
    private const val REQUEST_CODE_RETRY = 2002
    private const val REQUEST_CODE_REMINDER = 2003
    private const val REQUEST_CODE_REMINDER_START = 2004
    private const val REQUEST_CODE_DAY_ALARM = 2005
    private const val REQUEST_CODE_PRE_BOOKING = 2006
    private const val REQUEST_CODE_SMART_RECHECK = 2007
    private const val REQUEST_CODE_PRE_MIDNIGHT = 2008
    private const val REQUEST_CODE_TOMORROW_SUMMARY = 2009
    private const val REQUEST_CODE_BREAK_END = 2010
    const val ACTION_SCHEDULED_BOOKING = "com.mealbooker.app.ACTION_SCHEDULED_BOOKING"
    const val ACTION_RETRY_BEFORE_MIDNIGHT = "com.mealbooker.app.ACTION_RETRY_BEFORE_MIDNIGHT"
    const val ACTION_REMINDER_REPEAT = "com.mealbooker.app.ACTION_REMINDER_REPEAT"
    const val ACTION_REMINDER_START = "com.mealbooker.app.ACTION_REMINDER_START"
    const val ACTION_DAY_ALARM = "com.mealbooker.app.ACTION_DAY_ALARM"
    const val ACTION_BOOK_NOW = "com.mealbooker.app.ACTION_BOOK_NOW"
    const val ACTION_DISMISS_REMINDER = "com.mealbooker.app.ACTION_DISMISS_REMINDER"
    const val ACTION_PRE_BOOKING_WARNING = "com.mealbooker.app.ACTION_PRE_BOOKING_WARNING"
    const val ACTION_DELAY_BOOKING_5M = "com.mealbooker.app.ACTION_DELAY_BOOKING_5M"
    const val ACTION_SMART_RECHECK = "com.mealbooker.app.ACTION_SMART_RECHECK"
    const val ACTION_PRE_MIDNIGHT_CHECK = "com.mealbooker.app.ACTION_PRE_MIDNIGHT_CHECK"
    const val ACTION_TOMORROW_MEALS_SUMMARY = "com.mealbooker.app.ACTION_TOMORROW_MEALS_SUMMARY"
    const val ACTION_BREAK_ENDED = "com.mealbooker.app.ACTION_BREAK_ENDED"
    const val EXTRA_URGENT_DATES = "extra_urgent_dates"

    private val isoFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun getEffectiveConfigForDate(
        prefs: SecurePreferences,
        cal: Calendar
    ): SecurePreferences.DaySchedulerConfig? {
        val dateIso = isoFormat.format(cal.time)
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val dowConfig = prefs.getDaySchedulerConfig(dow)
        if (dowConfig.enabled) return dowConfig
        if (prefs.carryOverDateIso == dateIso && prefs.carryOverSourceDow in 1..7) {
            return prefs.getDaySchedulerConfig(prefs.carryOverSourceDow).copy(dayOfWeek = dow, enabled = true)
        }
        return null
    }

    fun getTodayEffectiveConfig(prefs: SecurePreferences): SecurePreferences.DaySchedulerConfig {
        val today = Calendar.getInstance()
        return getEffectiveConfigForDate(prefs, today)
            ?: prefs.getDaySchedulerConfig(today.get(Calendar.DAY_OF_WEEK))
    }

    /**
     * Returns the alert/reminder timing config for a given calendar date:
     * uses the day's own config if it's an active worker day, otherwise borrows
     * the reminder/alarm timing from the first enabled worker day (or default config)
     * so BookingAlertEvaluator can still warn about unbooked days before 12 AM.
     */
    fun getAlertConfigForDate(prefs: SecurePreferences, cal: Calendar): SecurePreferences.DaySchedulerConfig {
        getEffectiveConfigForDate(prefs, cal)?.let { return it }
        for (dow in Calendar.SUNDAY..Calendar.SATURDAY) {
            val cfg = prefs.getDaySchedulerConfig(dow)
            if (cfg.enabled) return cfg.copy(dayOfWeek = cal.get(Calendar.DAY_OF_WEEK))
        }
        return prefs.getDaySchedulerConfig(cal.get(Calendar.DAY_OF_WEEK))
    }

    fun getTodayAlertConfig(prefs: SecurePreferences): SecurePreferences.DaySchedulerConfig =
        getAlertConfigForDate(prefs, Calendar.getInstance())

    /**
     * Returns (dayOfWeek, hour, minute) for the next upcoming enabled auto-book run,
     * or null if NO scheduler day is enabled at all.
     */
    fun getNextScheduledAutoBook(prefs: SecurePreferences): Triple<Int, Int, Int>? {
        if (prefs.isOnBreak()) return null
        val now = Calendar.getInstance()
        for (offset in 0..7) {
            val dayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }
            val cfg = getEffectiveConfigForDate(prefs, dayCal) ?: continue
            val candidate = (dayCal.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, cfg.startHour)
                set(Calendar.MINUTE, cfg.startMinute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (candidate.after(now)) {
                return Triple(dayCal.get(Calendar.DAY_OF_WEEK), cfg.startHour, cfg.startMinute)
            }
        }
        return null
    }

    fun scheduleDailyBooking(context: Context) {
        val prefs = SecurePreferences(context)
        if (prefs.isOnBreak()) {
            cancelAllAlarms(context)
            scheduleBreakEndAlarm(context, prefs)
            return
        }
        val now = Calendar.getInstance()
        var nextTriggerMillis: Long? = null

        for (offset in 0..7) {
            val dayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }
            val cfg = getEffectiveConfigForDate(prefs, dayCal) ?: continue
            val (startH, startM) = com.mealbooker.app.actions.UserHabitLearner.getAdaptiveStartTime(context, cfg)
            val candidate = (dayCal.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, startH)
                set(Calendar.MINUTE, startM)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (candidate.after(now)) {
                nextTriggerMillis = candidate.timeInMillis
                break
            }
        }

        if (nextTriggerMillis == null) {
            cancelDailyBooking(context)
            scheduleNextAuxAlarms(context, prefs, now)
            return
        }

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, BookingAlarmReceiver::class.java).apply {
            action = ACTION_SCHEDULED_BOOKING
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_ALARM,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                nextTriggerMillis,
                pendingIntent
            )
        } catch (e: SecurityException) {
            alarmManager.set(
                AlarmManager.RTC_WAKEUP,
                nextTriggerMillis,
                pendingIntent
            )
        }

        // Schedule 5-minute pre-booking warning notification
        val warningAtMillis = nextTriggerMillis - 5L * 60L * 1000L
        if (warningAtMillis > now.timeInMillis) {
            scheduleExactBroadcast(context, REQUEST_CODE_PRE_BOOKING, ACTION_PRE_BOOKING_WARNING, warningAtMillis)
        }

        // Also schedule next Reminder Start & Day Alarm if enabled on an active day
        scheduleNextAuxAlarms(context, prefs, now)
    }

    /**
     * Pushes the next auto-booking start forward by 5 minutes from now.
     */
    fun delayBookingBy5Minutes(context: Context) {
        val triggerAt = System.currentTimeMillis() + 5L * 60L * 1000L
        scheduleExactBroadcast(context, REQUEST_CODE_ALARM, ACTION_SCHEDULED_BOOKING, triggerAt)
    }

    /**
     * Schedules a 30-minute recheck loop while enabled days are still missing tickets.
     */
    fun scheduleRecheckIn30Min(context: Context) {
        val midnight = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 55)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nextAt = Calendar.getInstance().apply {
            add(Calendar.MINUTE, 30)
        }
        if (!nextAt.before(midnight)) return
        scheduleExactBroadcast(context, REQUEST_CODE_SMART_RECHECK, ACTION_SMART_RECHECK, nextAt.timeInMillis)
    }

    fun cancelRecheckLoop(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, BookingAlarmReceiver::class.java).apply {
            action = ACTION_SMART_RECHECK
        }
        val pi = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_SMART_RECHECK,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pi)
    }

    /**
     * All tickets for enabled meals & days are confirmed:
     * cancels the 30-min recheck loop (sleeps the day) and schedules one final
     * safety recheck at 23:00 (1 hour before 12:00 AM) if today is a scheduler day.
     */
    fun sleepUntilPreMidnightCheck(context: Context) {
        cancelRecheckLoop(context)
        val prefs = SecurePreferences(context)
        val now = Calendar.getInstance()
        if (getEffectiveConfigForDate(prefs, now) == null) return

        val preMidnight = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (preMidnight.after(now)) {
            scheduleExactBroadcast(context, REQUEST_CODE_PRE_MIDNIGHT, ACTION_PRE_MIDNIGHT_CHECK, preMidnight.timeInMillis)
        }
    }

    private fun scheduleNextAuxAlarms(
        context: Context,
        prefs: SecurePreferences,
        now: Calendar
    ) {
        var nextRemMillis: Long? = null
        var nextAlarmMillis: Long? = null
        val learnedBest = com.mealbooker.app.actions.UserHabitLearner.getBestTime(context)
        for (offset in 0..7) {
            val dayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }
            // Only schedule reminders & day alarms on enabled Scheduler days (or active carry-over),
            // NEVER borrow another weekday's reminder onto a disabled day!
            val cfg = getEffectiveConfigForDate(prefs, dayCal) ?: continue
            if (nextRemMillis == null && cfg.reminderEnabled) {
                val (remH, remM) = if (learnedBest != null) {
                    if (learnedBest.first <= 18) {
                        // Learned hour is >= 6h before 12 AM -> focus notifications at learned time
                        learnedBest
                    } else {
                        // Learned hour is < 6h before 12 AM -> also allow earlier heads-up before 18:00
                        minOf(cfg.reminderHour, 17) to cfg.reminderMinute
                    }
                } else {
                    cfg.reminderHour to cfg.reminderMinute
                }
                val cand = (dayCal.clone() as Calendar).apply {
                    set(Calendar.HOUR_OF_DAY, remH)
                    set(Calendar.MINUTE, remM)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                if (cand.after(now)) nextRemMillis = cand.timeInMillis
            }
            if (nextAlarmMillis == null && cfg.alarmEnabled) {
                val cand = (dayCal.clone() as Calendar).apply {
                    set(Calendar.HOUR_OF_DAY, cfg.alarmHour)
                    set(Calendar.MINUTE, cfg.alarmMinute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                if (cand.after(now)) nextAlarmMillis = cand.timeInMillis
            }
            if (nextRemMillis != null && nextAlarmMillis != null) break
        }

        if (nextRemMillis != null) {
            scheduleExactBroadcast(context, REQUEST_CODE_REMINDER_START, ACTION_REMINDER_START, nextRemMillis)
        }
        if (nextAlarmMillis != null) {
            scheduleExactBroadcast(context, REQUEST_CODE_DAY_ALARM, ACTION_DAY_ALARM, nextAlarmMillis)
        }

        // Schedule daily "Tomorrow's Booked Meals" summary in the last 6h before 12 AM (learner-timed)
        if (prefs.notifyTomorrowSummary) {
            val (sumH, sumM) = com.mealbooker.app.actions.UserHabitLearner.getTomorrowSummaryTime(context)
            val sumCal = (now.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, sumH)
                set(Calendar.MINUTE, sumM)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (!sumCal.after(now)) {
                sumCal.add(Calendar.DAY_OF_YEAR, 1)
            }
            scheduleExactBroadcast(
                context,
                REQUEST_CODE_TOMORROW_SUMMARY,
                ACTION_TOMORROW_MEALS_SUMMARY,
                sumCal.timeInMillis
            )
        }
    }

    fun cancelDailyBooking(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, BookingAlarmReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_ALARM,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pendingIntent)
    }

    fun cancelAllAlarms(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val allActions = listOf(
            REQUEST_CODE_ALARM to ACTION_SCHEDULED_BOOKING,
            REQUEST_CODE_RETRY to ACTION_RETRY_BEFORE_MIDNIGHT,
            REQUEST_CODE_REMINDER to ACTION_REMINDER_REPEAT,
            REQUEST_CODE_REMINDER_START to ACTION_REMINDER_START,
            REQUEST_CODE_DAY_ALARM to ACTION_DAY_ALARM,
            REQUEST_CODE_PRE_BOOKING to ACTION_PRE_BOOKING_WARNING,
            REQUEST_CODE_SMART_RECHECK to ACTION_SMART_RECHECK,
            REQUEST_CODE_PRE_MIDNIGHT to ACTION_PRE_MIDNIGHT_CHECK,
            REQUEST_CODE_TOMORROW_SUMMARY to ACTION_TOMORROW_MEALS_SUMMARY,
            REQUEST_CODE_BREAK_END to ACTION_BREAK_ENDED
        )
        for ((code, act) in allActions) {
            val intent = Intent(context, BookingAlarmReceiver::class.java).apply { action = act }
            val pi = PendingIntent.getBroadcast(
                context,
                code,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarmManager.cancel(pi)
        }
        cancelDailyBooking(context)
        runCatching {
            androidx.work.WorkManager.getInstance(context)
                .cancelUniqueWork("mealbooker_network_retry_todo")
        }
        com.mealbooker.app.actions.MelloBrain.cancelPendingAlertNotifications(context)
    }

    fun startBreak(context: Context, returnDateIso: String) {
        val prefs = SecurePreferences(context)
        if (!SecurePreferences.isBreakActiveOnDate(returnDateIso)) return
        prefs.breakUntilDateIso = returnDateIso
        com.mealbooker.app.actions.BookingPlanner.clearPendingTodo(context)
        cancelAllAlarms(context)
        scheduleBreakEndAlarm(context, prefs)
    }

    fun endBreakEarly(context: Context) {
        val prefs = SecurePreferences(context)
        prefs.clearBreak()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, BookingAlarmReceiver::class.java).apply { action = ACTION_BREAK_ENDED }
        val pi = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_BREAK_END,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pi)
        scheduleDailyBooking(context)
    }

    private fun scheduleBreakEndAlarm(context: Context, prefs: SecurePreferences) {
        val raw = prefs.breakUntilDateIso
        val returnLocal = runCatching { java.time.LocalDate.parse(raw) }.getOrNull() ?: return
        val returnCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, returnLocal.year)
            set(Calendar.MONTH, returnLocal.monthValue - 1)
            set(Calendar.DAY_OF_MONTH, returnLocal.dayOfMonth)
            set(Calendar.HOUR_OF_DAY, 8)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val workerCfg = getEffectiveConfigForDate(prefs, returnCal)
        if (workerCfg != null) {
            val workerStartMins = workerCfg.startHour * 60 + workerCfg.startMinute
            val targetMins = minOf(8 * 60, (workerStartMins - 10).coerceAtLeast(5))
            returnCal.set(Calendar.HOUR_OF_DAY, targetMins / 60)
            returnCal.set(Calendar.MINUTE, targetMins % 60)
        }
        val triggerAt = maxOf(returnCal.timeInMillis, System.currentTimeMillis() + 5_000L)
        scheduleExactBroadcast(context, REQUEST_CODE_BREAK_END, ACTION_BREAK_ENDED, triggerAt)
    }

    /**
     * Marks a temporary carry-over to tomorrow using today's config so tomorrow runs
     * automatically even if tomorrow's weekday schedule is OFF.
     */
    fun carryOverToTomorrow(context: Context) {
        val prefs = SecurePreferences(context)
        val today = Calendar.getInstance()
        val tomorrow = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
        val tomorrowIso = isoFormat.format(tomorrow.time)
        val tomorrowCfg = prefs.getDaySchedulerConfig(tomorrow.get(Calendar.DAY_OF_WEEK))
        if (!tomorrowCfg.enabled) {
            val todayEffective = getEffectiveConfigForDate(prefs, today)
            val sourceDow = if (prefs.carryOverDateIso == isoFormat.format(today.time) && prefs.carryOverSourceDow in 1..7) {
                prefs.carryOverSourceDow
            } else {
                todayEffective?.dayOfWeek ?: today.get(Calendar.DAY_OF_WEEK)
            }
            prefs.carryOverDateIso = tomorrowIso
            prefs.carryOverSourceDow = sourceDow
        }
        scheduleDailyBooking(context)
    }

    /**
     * Schedules the next retry using the active day's `retryCount` and `retryGapMinutes`.
     * If retries are exhausted or would cross midnight, carries the task over to tomorrow.
     * Returns true if another retry was scheduled for today, false if carried over to tomorrow.
     */
    fun scheduleRetryAfterGap(context: Context): Boolean {
        val prefs = SecurePreferences(context)
        val cfg = getTodayEffectiveConfig(prefs)
        val todayIso = isoFormat.format(Calendar.getInstance().time)
        if (prefs.retryTrackingDateIso != todayIso) {
            prefs.retryTrackingDateIso = todayIso
            prefs.retryAttemptsUsedToday = 0
        }

        if (prefs.retryAttemptsUsedToday >= cfg.retryCount) {
            carryOverToTomorrow(context)
            return false
        }

        val now = Calendar.getInstance()
        val midnight = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 55)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val retryAt = Calendar.getInstance().apply {
            add(Calendar.MINUTE, cfg.retryGapMinutes.coerceAtLeast(5))
        }

        if (!retryAt.before(midnight)) {
            carryOverToTomorrow(context)
            return false
        }

        prefs.retryAttemptsUsedToday = prefs.retryAttemptsUsedToday + 1
        scheduleExactBroadcast(context, REQUEST_CODE_RETRY, ACTION_RETRY_BEFORE_MIDNIGHT, retryAt.timeInMillis)
        return true
    }

    /**
     * Schedules the next reminder repeat using the active day's `reminderRepeatCount` and `reminderIntervalMinutes`.
     */
    fun scheduleNextReminder(context: Context): Boolean {
        val prefs = SecurePreferences(context)
        val cfg = getTodayAlertConfig(prefs)
        if (!cfg.reminderEnabled || cfg.reminderRepeatCount <= 0) return false

        val todayIso = isoFormat.format(Calendar.getInstance().time)
        if (prefs.reminderTrackingDateIso != todayIso) {
            prefs.reminderTrackingDateIso = todayIso
            prefs.reminderRepeatsUsedToday = 0
        }
        if (prefs.reminderRepeatsUsedToday >= cfg.reminderRepeatCount) return false

        val midnight = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 55)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nextAt = Calendar.getInstance().apply {
            add(Calendar.MINUTE, cfg.reminderIntervalMinutes.coerceAtLeast(5))
        }
        if (!nextAt.before(midnight)) return false

        prefs.reminderRepeatsUsedToday = prefs.reminderRepeatsUsedToday + 1
        scheduleExactBroadcast(context, REQUEST_CODE_REMINDER, ACTION_REMINDER_REPEAT, nextAt.timeInMillis)
        return true
    }

    /**
     * Schedules a snoozed alarm before 23:55 (5 minutes before 12:00 AM).
     */
    fun scheduleSnoozeAlarm(context: Context, snoozeMinutes: Int) {
        val midnight = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 55)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val target = Calendar.getInstance().apply {
            add(Calendar.MINUTE, snoozeMinutes.coerceAtLeast(1))
        }
        if (!target.before(midnight)) return
        scheduleExactBroadcast(context, REQUEST_CODE_DAY_ALARM, ACTION_DAY_ALARM, target.timeInMillis)
    }

    /**
     * Schedules a retry before 12:00 AM (midnight) when paused or when the PROGRES restaurant list fails to load.
     */
    fun scheduleRetryBeforeMidnight(context: Context): Boolean = scheduleRetryAfterGap(context)

    private fun scheduleExactBroadcast(context: Context, requestCode: Int, actionName: String, triggerAtMillis: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, BookingAlarmReceiver::class.java).apply {
            action = actionName
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        } catch (e: SecurityException) {
            alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
    }

    fun triggerNow(context: Context, isManual: Boolean = false, bookAllAvailableDays: Boolean = false) {
        // Issue fresh single-use execution token
        AutomationDispatcher.issueBookingToken(isManual = isManual, bookAllAvailableDays = bookAllAvailableDays)
        ProgresAccessibilityService.instance?.startSessionWatch()
        launchProgres(context)
    }

    fun triggerSingleMealBooking(context: Context, batch: com.mealbooker.app.actions.BookingBatch) {
        AutomationDispatcher.issueSingleMealBookingToken(batch)
        ProgresAccessibilityService.instance?.startSessionWatch()
        launchProgres(context)
    }

    /**
     * Issues a dry-run test token that replays all recorded steps on PROGRES
     * without pressing Confirm (no real booking is made).
     */
    fun triggerDryRunTest(context: Context) {
        AutomationDispatcher.issueDryRunTestToken()
        ProgresAccessibilityService.instance?.startSessionWatch()
        launchProgres(context)
    }

    fun launchProgres(context: Context) {
        val launchIntent = context.packageManager.getLaunchIntentForPackage("app.progres.webetu")
            ?: Intent(Intent.ACTION_MAIN).apply {
                component = android.content.ComponentName("app.progres.webetu", "app.progres.webetu.MainActivity")
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            val svc = ProgresAccessibilityService.instance
            if (context !is android.app.Activity && svc != null) {
                svc.startActivity(launchIntent)
            } else {
                context.startActivity(launchIntent)
            }
        } catch (e: Exception) {
            try {
                context.startActivity(launchIntent)
            } catch (e2: Exception) {
                e2.printStackTrace()
            }
        }
    }
}
