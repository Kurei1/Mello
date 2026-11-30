package com.mealbooker.app.actions

import android.content.Context
import com.mealbooker.app.data.pref.SecurePreferences
import com.mealbooker.app.service.BookingScheduler
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Adaptive habit-learning engine for Mello.
 *
 * Tracks when the user actually answers/lets booking happen vs. when they miss/delay/dismiss.
 * - Requires at least [MIN_SCHEDULER_DAYS] (5) distinct ENABLED scheduler days before adapting
 *   (days where the scheduler is OFF do NOT count toward the 5-day threshold).
 * - Learns the user's most responsive hour (e.g. 9:00 AM) and adapts auto-booking start time
 *   & notification focus accordingly.
 * - Respects the 6-hour-before-midnight (18:00) safety window:
 *   * If preferred hour is >= 6h before 12 AM (i.e. <= 18:00), focuses notifications at that hour.
 *   * If preferred hour is < 6h before 12 AM (i.e. > 18:00), also allows notifications before 18:00.
 */
object UserHabitLearner {
    private const val PREFS_NAME = "mello_habit_learner"
    private const val KEY_SCHEDULER_DAYS = "learned_scheduler_days"
    private const val KEY_ANSWERED_COUNTS = "answered_counts_24"
    private const val KEY_MISSED_COUNTS = "missed_counts_24"
    private const val KEY_MINUTE_SUMS = "minute_sums_24"
    private const val KEY_LAST_RECHECK_NOTIF_MS = "last_recheck_notif_ms"
    private const val MIN_SCHEDULER_DAYS = 5

    private val isoFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun loadIntArray24(context: Context, key: String): IntArray {
        val raw = prefs(context).getString(key, null) ?: return IntArray(24)
        return try {
            val arr = JSONArray(raw)
            IntArray(24) { i -> arr.optInt(i, 0) }
        } catch (_: Exception) {
            IntArray(24)
        }
    }

    private fun saveIntArray24(context: Context, key: String, values: IntArray) {
        val arr = JSONArray()
        for (v in values) arr.put(v)
        prefs(context).edit().putString(key, arr.toString()).apply()
    }

    /**
     * Records a successful user engagement (auto-booking succeeded, user clicked Book Now / Start Now,
     * or user accepted AlarmActivity). Only counts toward the 5-day learning threshold when today
     * is an enabled scheduler day.
     */
    fun recordAnswered(context: Context) {
        val now = Calendar.getInstance()
        val hour = now.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
        val minute = now.get(Calendar.MINUTE).coerceIn(0, 59)

        val answered = loadIntArray24(context, KEY_ANSWERED_COUNTS)
        answered[hour] = answered[hour] + 1
        saveIntArray24(context, KEY_ANSWERED_COUNTS, answered)

        val minuteSums = loadIntArray24(context, KEY_MINUTE_SUMS)
        minuteSums[hour] = minuteSums[hour] + minute
        saveIntArray24(context, KEY_MINUTE_SUMS, minuteSums)

        // Only count distinct days where the scheduler is actually enabled (OFF days don't count)
        val secPrefs = SecurePreferences(context)
        if (BookingScheduler.getEffectiveConfigForDate(secPrefs, now) != null) {
            val todayIso = isoFormat.format(now.time)
            val days = (prefs(context).getStringSet(KEY_SCHEDULER_DAYS, emptySet()) ?: emptySet()).toMutableSet()
            if (days.add(todayIso)) {
                prefs(context).edit().putStringSet(KEY_SCHEDULER_DAYS, days).apply()
            }
        }
    }

    /**
     * Records a missed/unanswered attempt (phone locked, offline, snoozed, delayed +5m, or dismissed).
     */
    fun recordMissed(context: Context) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
        val missed = loadIntArray24(context, KEY_MISSED_COUNTS)
        missed[hour] = missed[hour] + 1
        saveIntArray24(context, KEY_MISSED_COUNTS, missed)
    }

    fun learnedSchedulerDayCount(context: Context): Int =
        prefs(context).getStringSet(KEY_SCHEDULER_DAYS, emptySet())?.size ?: 0

    fun isReady(context: Context): Boolean = learnedSchedulerDayCount(context) >= MIN_SCHEDULER_DAYS

    /**
     * Returns the user's most responsive (hour, minute) once >= 5 enabled scheduler days have been learned.
     */
    fun getBestTime(context: Context): Pair<Int, Int>? {
        if (!isReady(context)) return null
        val answered = loadIntArray24(context, KEY_ANSWERED_COUNTS)
        val missed = loadIntArray24(context, KEY_MISSED_COUNTS)
        val minuteSums = loadIntArray24(context, KEY_MINUTE_SUMS)

        var bestHour = -1
        var bestScore = -1.0
        for (h in 6..23) {
            val a = answered[h]
            if (a <= 0) continue
            val m = missed[h]
            // Bayesian answer-rate weighted by log-frequency so consistently answered hours win
            val rate = (a + 0.5) / (a + m + 1.5)
            val score = rate * (1.0 + kotlin.math.ln(a.toDouble() + 1.0))
            if (score > bestScore) {
                bestScore = score
                bestHour = h
            }
        }
        if (bestHour < 0) return null
        val avgMin = (minuteSums[bestHour] / answered[bestHour].coerceAtLeast(1))
        val roundedMin = ((avgMin + 2) / 5) * 5
        return bestHour to roundedMin.coerceIn(0, 55)
    }

    /**
     * Returns the effective auto-booking start (hour, minute) for a day config:
     * - Before 5 learned scheduler days -> uses the user's configured [baseCfg] time.
     * - After >= 5 learned scheduler days -> adapts to the user's best responsive time.
     */
    fun getAdaptiveStartTime(
        context: Context,
        baseCfg: SecurePreferences.DaySchedulerConfig
    ): Pair<Int, Int> {
        val learned = getBestTime(context) ?: return baseCfg.startHour to baseCfg.startMinute
        return learned
    }

    /**
     * Decides whether a 30-minute recheck should surface a notification right now:
     * - Focuses notifications on the user's learned responsive hour if it is >= 6h before 12 AM (<= 18:00).
     * - If the learned hour is < 6h before 12 AM (> 18:00), also allows notifications before 18:00.
     * - Always allows urgent notifications in the final 2 hours before midnight (>= 22:00).
     * - Enforces a minimum cooldown so 30-min rechecks don't spam every 30 min outside peak hours.
     */
    fun shouldNotifyOnRecheck(context: Context): Boolean {
        val now = Calendar.getInstance()
        val nowHour = now.get(Calendar.HOUR_OF_DAY)
        val nowMs = System.currentTimeMillis()
        val lastNotifMs = prefs(context).getLong(KEY_LAST_RECHECK_NOTIF_MS, 0L)

        // Always allow in final 2 hours before midnight (every 30 min)
        if (nowHour >= 22) {
            return (nowMs - lastNotifMs) >= 28L * 60_000L
        }

        val best = getBestTime(context)
        if (best == null) {
            // Not yet learned (< 5 scheduler days): notify at most once per 60 minutes during rechecks
            return (nowMs - lastNotifMs) >= 58L * 60_000L
        }

        val bestHour = best.first
        val nearBestHour = kotlin.math.abs(nowHour - bestHour) <= 1

        // Rule: Focus on learned hour if it's >= 6h before 12 AM (bestHour <= 18);
        // if learned hour is < 6h before 12 AM (bestHour > 18), also allow before 18:00 (e.g. 15:00..17:59).
        val inFocusWindow = if (bestHour <= 18) {
            nearBestHour || nowHour >= 20
        } else {
            nearBestHour || nowHour in 15..17 || nowHour >= 18
        }

        val minGapMs = if (nearBestHour) 28L * 60_000L else 90L * 60_000L
        return inFocusWindow && (nowMs - lastNotifMs) >= minGapMs
    }

    fun markRecheckNotifSent(context: Context) {
        prefs(context).edit().putLong(KEY_LAST_RECHECK_NOTIF_MS, System.currentTimeMillis()).apply()
    }

    /**
     * Returns the learned (hour, minute) inside the last 6 hours before 12:00 AM (18:00..22:55)
     * for the daily "Tomorrow's Booked Meals" summary notification so the user remembers
     * what meals & restaurants are booked before midnight.
     * Defaults to 20:00 if no evening habit data has been recorded yet.
     */
    fun getTomorrowSummaryTime(context: Context): Pair<Int, Int> {
        val answered = loadIntArray24(context, KEY_ANSWERED_COUNTS)
        val missed = loadIntArray24(context, KEY_MISSED_COUNTS)
        val minuteSums = loadIntArray24(context, KEY_MINUTE_SUMS)

        var bestHour = -1
        var bestScore = -1.0
        for (h in 18..22) {
            val a = answered[h]
            if (a <= 0) continue
            val m = missed[h]
            val rate = (a + 0.5) / (a + m + 1.5)
            val score = rate * (1.0 + kotlin.math.ln(a.toDouble() + 1.0))
            if (score > bestScore) {
                bestScore = score
                bestHour = h
            }
        }
        if (bestHour < 0) return 20 to 0
        val avgMin = minuteSums[bestHour] / answered[bestHour].coerceAtLeast(1)
        val roundedMin = ((avgMin + 2) / 5) * 5
        return bestHour to roundedMin.coerceIn(0, 55)
    }
}
