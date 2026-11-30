package com.mealbooker.app.actions

import android.content.Context
import com.mealbooker.app.data.pref.SecurePreferences
import com.mealbooker.app.service.BookingScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class AlertEvaluation(
    val urgentDays: List<BookableDayInfo>,
    val bookableDays: List<BookableDayInfo>
) {
    val shouldNotifyOrAlarm: Boolean get() = urgentDays.isNotEmpty()
    val urgentDateIsos: List<String> get() = urgentDays.map { it.dateIso }

    fun formatUrgentSummary(lang: String): String {
        if (urgentDays.isEmpty()) return ""
        return urgentDays.joinToString(" • ") { day ->
            val dayName = dayNameFor(day.dayOfWeek, lang)
            val mealsStr = day.pendingMeals.joinToString(", ") { meal ->
                when (lang) {
                    "fr" -> when (meal) {
                        MealKind.BREAKFAST -> "Petit-déj"
                        MealKind.LUNCH -> "Déjeuner"
                        MealKind.DINNER -> "Dîner"
                    }
                    "en" -> when (meal) {
                        MealKind.BREAKFAST -> "Breakfast"
                        MealKind.LUNCH -> "Lunch"
                        MealKind.DINNER -> "Dinner"
                    }
                    else -> meal.arText
                }
            }
            "$dayName ($mealsStr)"
        }
    }

    private fun dayNameFor(dow: Int, lang: String): String = when (lang) {
        "fr" -> when (dow) {
            Calendar.SUNDAY -> "Dimanche"
            Calendar.MONDAY -> "Lundi"
            Calendar.TUESDAY -> "Mardi"
            Calendar.WEDNESDAY -> "Mercredi"
            Calendar.THURSDAY -> "Jeudi"
            Calendar.FRIDAY -> "Vendredi"
            Calendar.SATURDAY -> "Samedi"
            else -> ""
        }
        "en" -> when (dow) {
            Calendar.SUNDAY -> "Sunday"
            Calendar.MONDAY -> "Monday"
            Calendar.TUESDAY -> "Tuesday"
            Calendar.WEDNESDAY -> "Wednesday"
            Calendar.THURSDAY -> "Thursday"
            Calendar.FRIDAY -> "Friday"
            Calendar.SATURDAY -> "Saturday"
            else -> ""
        }
        else -> when (dow) {
            Calendar.SUNDAY -> "الأحد"
            Calendar.MONDAY -> "الإثنين"
            Calendar.TUESDAY -> "الثلاثاء"
            Calendar.WEDNESDAY -> "الأربعاء"
            Calendar.THURSDAY -> "الخميس"
            Calendar.FRIDAY -> "الجمعة"
            Calendar.SATURDAY -> "السبت"
            else -> ""
        }
    }
}

/**
 * Smart Scheduler & Alert Evaluator:
 * Evaluates the relation between:
 *  1) Enabled meal days (DaySchedule)
 *  2) Confirmed tickets in History (AppDatabase)
 *  3) Auto-worker scheduled days (SecurePreferences DaySchedulerConfig)
 *  4) User-dismissed / settled dates
 *
 * Rules for each upcoming day D at offset k in 1..3:
 *  - Day OFF (no meals enabled) -> GOOD
 *  - Day enabled & all meals confirmed in History -> GOOD
 *  - Day already dismissed/settled by user -> GOOD
 *  - An auto-worker day is still scheduled BEFORE D (offset w < k, or today before worker start) -> GOOD
 *  - Otherwise (no worker day before D, e.g. day after booker or tomorrow needing booking before 12 AM) -> URGENT
 */
object BookingAlertEvaluator {
    private val isoFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    suspend fun evaluate(context: Context): AlertEvaluation {
        val prefs = SecurePreferences(context)
        val now = Calendar.getInstance()
        val todayIso = isoFormat.format(now.time)

        // Prune settled dates strictly older than today
        val currentSettled = prefs.settledAlertDates
        val activeSettled = currentSettled.filter { it >= todayIso }.toSet()
        if (activeSettled.size != currentSettled.size) {
            prefs.settledAlertDates = activeSettled
        }

        val bookableDays = BookingPlanner.getBookableDays(context)

        // Check if today itself is an enabled auto-worker day whose scheduled run is still upcoming
        val todayWorkerCfg = BookingScheduler.getEffectiveConfigForDate(prefs, now)
        val todayWorkerStillAhead = if (todayWorkerCfg != null && !prefs.terminateAutoAssistant) {
            val workerStart = (now.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, todayWorkerCfg.startHour)
                set(Calendar.MINUTE, todayWorkerCfg.startMinute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            now.before(workerStart)
        } else {
            false
        }

        val urgent = mutableListOf<BookableDayInfo>()
        for (day in bookableDays) {
            // 1. Day OFF or all enabled meals already booked -> GOOD
            if (day.pendingMeals.isEmpty()) continue

            // 2. Already dismissed/settled by the user -> GOOD
            if (day.dateIso in activeSettled) continue

            // 3. If today's auto-worker hasn't even run yet, wait for it -> GOOD
            if (todayWorkerStillAhead) continue

            // 4. On a disabled (non-scheduler) day, ONLY tomorrow (offset == 1) actually expires at 12:00 AM tonight!
            // Days +2 and +3 do NOT expire at midnight tonight, so never false-alarm about them on an off-day.
            if (todayWorkerCfg == null && day.offsetFromToday > 1) continue

            // 5. Check if there is an enabled scheduler day strictly between today and D (offset 1..k-1),
            // regardless of terminateAutoAssistant (because that day will handle booking OR reminding for D!).
            var workerBeforeDay = false
            for (w in 1 until day.offsetFromToday) {
                val workerCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, w) }
                if (BookingScheduler.getEffectiveConfigForDate(prefs, workerCal) != null) {
                    workerBeforeDay = true
                    break
                }
            }
            if (workerBeforeDay) continue

            // 6. Enabled, unbooked, not settled, and no scheduled day ahead before this day -> URGENT!
            urgent.add(day)
        }

        return AlertEvaluation(urgentDays = urgent, bookableDays = bookableDays)
    }

    fun evaluateBlocking(context: Context): AlertEvaluation = try {
        runBlocking(Dispatchers.IO) { evaluate(context) }
    } catch (_: Exception) {
        AlertEvaluation(urgentDays = emptyList(), bookableDays = emptyList())
    }

    fun markDatesSettled(context: Context, dateIsos: Collection<String>) {
        if (dateIsos.isEmpty()) return
        val prefs = SecurePreferences(context)
        val todayIso = isoFormat.format(Calendar.getInstance().time)
        val updated = prefs.settledAlertDates
            .filter { it >= todayIso }
            .toMutableSet()
            .apply { addAll(dateIsos) }
        prefs.settledAlertDates = updated
    }

    fun clearSettledDates(context: Context) {
        val prefs = SecurePreferences(context)
        prefs.settledAlertDates = emptySet()
    }
}
