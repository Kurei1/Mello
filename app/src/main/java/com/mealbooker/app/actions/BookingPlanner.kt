package com.mealbooker.app.actions

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.mealbooker.app.Constants
import com.mealbooker.app.data.db.AppDatabase
import com.mealbooker.app.data.log.MelloLogger
import com.mealbooker.app.data.model.BookingLog
import com.mealbooker.app.data.model.DaySchedule
import com.mealbooker.app.data.pref.SecurePreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

enum class MealKind(val code: String, val arText: String, val texts: List<String>) {
    BREAKFAST("breakfast", Constants.TXT_BREAKFAST, listOf("فطور الصباح", "فطور", "Breakfast", "Petit-déjeuner", "Petit déjeuner")),
    LUNCH("lunch", Constants.TXT_LUNCH, listOf("الغداء", "غداء", "Lunch", "Déjeuner")),
    DINNER("dinner", Constants.TXT_DINNER, listOf("العشاء", "عشاء", "Dinner", "Dîner"))
}

data class BookableDayInfo(
    val offsetFromToday: Int,     // 1, 2, or 3
    val dateIso: String,          // yyyy-MM-dd
    val dayOfWeek: Int,           // Calendar.SUNDAY .. Calendar.SATURDAY
    val dayOfMonth: Int,          // 1 .. 31 (matches number shown on PROGRES day card)
    val schedule: DaySchedule,
    val bookedMeals: Set<MealKind>,
    val pendingMeals: List<MealKind>
)

data class BookingBatch(
    val targetDatesIso: List<String>,
    val dayNumbers: List<Int>,
    val dayOfWeeks: List<Int>,
    val meal: MealKind,
    val restaurant: String
)

data class ActionResult(
    val success: Boolean,
    val message: String,
    val batches: List<BookingBatch> = emptyList()
)

object BookingPlanner {
    private val isoFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val NUMBER_TOKEN_REGEX = Regex("\\d+")

    private val ARABIC_MONTHS = mapOf(
        "جانفي" to 1, "يناير" to 1, "janvier" to 1, "janv" to 1, "january" to 1,
        "فيفري" to 2, "فبراير" to 2, "février" to 2, "fevrier" to 2, "févr" to 2, "fevr" to 2, "february" to 2,
        "مارس" to 3, "mars" to 3, "march" to 3,
        "افريل" to 4, "ابريل" to 4, "avril" to 4, "april" to 4,
        "ماي" to 5, "مايو" to 5, "mai" to 5, "may" to 5,
        "جوان" to 6, "يونيو" to 6, "juin" to 6, "june" to 6,
        "جويلية" to 7, "يوليو" to 7, "juillet" to 7, "juil" to 7, "july" to 7,
        "اوت" to 8, "اغسطس" to 8, "août" to 8, "aout" to 8, "august" to 8,
        "سبتمبر" to 9, "septembre" to 9, "sept" to 9, "september" to 9,
        "اكتوبر" to 10, "أكتوبر" to 10, "octobre" to 10, "october" to 10,
        "نوفمبر" to 11, "novembre" to 11, "november" to 11,
        "ديسمبر" to 12, "décembre" to 12, "decembre" to 12, "déc" to 12, "december" to 12
    )

    private val ABBREV_MONTHS = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "avr" to 4,
        "may" to 5, "jun" to 6, "jul" to 7, "aug" to 8, "sep" to 9,
        "oct" to 10, "nov" to 11, "dec" to 12
    )

    fun normalizeDigits(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when (ch) {
                in '٠'..'٩' -> sb.append(('0'.code + (ch - '٠')).toChar())
                in '۰'..'۹' -> sb.append(('0'.code + (ch - '۰')).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun normalizeDateText(s: String): String = normalizeDigits(s)
        .replace('أ', 'ا')
        .replace('إ', 'ا')
        .replace('آ', 'ا')
        .lowercase(Locale.ROOT)

    fun normalizeRestaurantName(name: String): String = normalizeDigits(name)
        .replace('أ', 'ا')
        .replace('إ', 'ا')
        .replace('آ', 'ا')
        .replace('ة', 'ه')
        .replace('ى', 'ي')
        .replace(Regex("[-،,._•/…]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .lowercase(Locale.ROOT)

    fun restaurantsMatch(a: String, b: String): Boolean {
        val na = normalizeRestaurantName(a)
        val nb = normalizeRestaurantName(b)
        if (na.isBlank() || nb.isBlank()) return false
        if (na == nb) return true
        if (NUMBER_TOKEN_REGEX.findAll(na).map { it.value }.toList() !=
            NUMBER_TOKEN_REGEX.findAll(nb).map { it.value }.toList()
        ) return false
        val shorter = if (na.length <= nb.length) na else nb
        val longer = if (na.length <= nb.length) nb else na
        if (shorter.length < 8) return false
        if (shorter.split(' ').size < 2) return false
        return longer.contains(shorter) && shorter.length * 10 >= longer.length * 7
    }

    fun ticketMatchesDate(rawDate: String, dateIso: String, dayOfMonth: Int, month1Based: Int): Boolean {
        val norm = normalizeDateText(rawDate)
        if (norm.contains(dateIso)) return true
        val dayMatch = Regex("""\b0?$dayOfMonth\b""").containsMatchIn(norm)
        if (!dayMatch) return false
        val parsedMonth = ARABIC_MONTHS.entries.firstOrNull { norm.contains(it.key) }?.value
            ?: ABBREV_MONTHS.entries.firstOrNull {
                Regex("""\b${Regex.escape(it.key)}\.?""").containsMatchIn(norm)
            }?.value
        return parsedMonth == null || parsedMonth == month1Based
    }

    /**
     * Reads today's date, inspects the next 3 bookable days (today+1..today+3),
     * merges weekly DaySchedule rules with confirmed History logs (or live MY_BOOKINGS tickets).
     */
    suspend fun getBookableDays(
        context: Context,
        liveTicketsOverride: List<BookingLog>? = null
    ): List<BookableDayInfo> {
        val db = AppDatabase.getDatabase(context)
        val dao = db.mealDao()
        val prefs = SecurePreferences(context)
        val schedulesByDow = dao.getAllSchedulesSync().associateBy { it.dayOfWeek }

        val sevenDaysAgo = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        val recentLogs = liveTicketsOverride ?: dao.getSuccessfulLogsSince(sevenDaysAgo)

        val result = mutableListOf<BookableDayInfo>()
        for (offset in 1..3) {
            val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }
            val dateIso = isoFormat.format(cal.time)
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            val dom = cal.get(Calendar.DAY_OF_MONTH)
            val month1Based = cal.get(Calendar.MONTH) + 1

            val schedule = schedulesByDow[dow] ?: DaySchedule(
                dayOfWeek = dow,
                dayNameEn = "",
                dayNameAr = Constants.ARABIC_DAYS.getOrElse(dow - 1) { "" },
                bookLunch = dow in Calendar.MONDAY..Calendar.THURSDAY
            )

            // Check History / live PROGRES tickets (Prev) for already-confirmed meals on this exact date
            val dayLogs = recentLogs.filter { ticketMatchesDate(it.targetDate, dateIso, dom, month1Based) }
            val bookedRestaurantsByMeal = mutableMapOf<MealKind, String>()
            for (log in dayLogs) {
                val mt = log.mealType.trim().lowercase(Locale.ROOT)
                when {
                    mt.contains("breakfast") || mt.contains("فطور") || mt.contains("petit") ->
                        bookedRestaurantsByMeal[MealKind.BREAKFAST] = log.restaurant
                    mt.contains("dinner") || mt.contains("عشاء") || mt.contains("dîner") || mt.contains("diner") ->
                        bookedRestaurantsByMeal[MealKind.DINNER] = log.restaurant
                    mt.contains("lunch") || mt.contains("غداء") || mt.contains("غذاء") || mt.contains("déjeuner") || mt.contains("dejeuner") ->
                        bookedRestaurantsByMeal[MealKind.LUNCH] = log.restaurant
                }
            }

            val enabledMeals = buildList {
                if (schedule.bookBreakfast) add(MealKind.BREAKFAST)
                if (schedule.bookLunch) add(MealKind.LUNCH)
                if (schedule.bookDinner) add(MealKind.DINNER)
            }

            // A meal is considered satisfied ONLY if Prev has it booked at the SAME desired restaurant.
            // If the user changed the restaurant in Mello (Mrev/Agenda), treat it as pending so Mello updates it!
            val booked = mutableSetOf<MealKind>()
            val pending = mutableListOf<MealKind>()
            for (meal in enabledMeals) {
                val existingRest = bookedRestaurantsByMeal[meal]
                if (existingRest == null) {
                    pending.add(meal)
                } else {
                    val primaryRestaurant = when (meal) {
                        MealKind.BREAKFAST -> schedule.breakfastRestaurant
                        MealKind.LUNCH -> schedule.lunchRestaurant
                        MealKind.DINNER -> schedule.dinnerRestaurant
                    }?.takeIf { it.isNotBlank() } ?: prefs.defaultRestaurant.trim()
                    val desiredRestaurant = prefs.resolveRestaurantForDate(dow, meal.code, primaryRestaurant, cal)
                    if (desiredRestaurant.isNotBlank() && existingRest.isNotBlank() &&
                        !restaurantsMatch(existingRest, desiredRestaurant)
                    ) {
                        val mismatchMsg = "date=$dateIso meal=${meal.code} mismatch existing='$existingRest' vs desired='$desiredRestaurant'"
                        Log.i("BookingPlanner", mismatchMsg)
                        MelloLogger.i("Planner", mismatchMsg)
                        // Restaurant changed in Mello vs Prev -> rebook to update it!
                        pending.add(meal)
                    } else {
                        booked.add(meal)
                    }
                }
            }

            val summaryMsg = "date=$dateIso liveOverride=${liveTicketsOverride != null} matchedTickets=${dayLogs.size} booked=${booked.map { it.code }} pending=${pending.map { it.code }}"
            Log.i("BookingPlanner", summaryMsg)
            MelloLogger.i("Planner", summaryMsg)

            result.add(
                BookableDayInfo(
                    offsetFromToday = offset,
                    dateIso = dateIso,
                    dayOfWeek = dow,
                    dayOfMonth = dom,
                    schedule = schedule,
                    bookedMeals = booked,
                    pendingMeals = pending
                )
            )
        }
        return result
    }

    /**
     * Groups all pending (enabled & not yet reserved) meals across today+1..today+3
     * into PROGRES-compatible batches: same (meal, restaurant) can share up to 3 days.
     */
    suspend fun buildBookingPlan(
        context: Context,
        respectWorkerOwnership: Boolean = true
    ): List<BookingBatch> =
        buildBookingPlanFromTickets(context, liveTickets = null, respectWorkerOwnership = respectWorkerOwnership)

    suspend fun buildBookingPlanFromTickets(
        context: Context,
        liveTickets: List<BookingLog>?,
        respectWorkerOwnership: Boolean = true
    ): List<BookingBatch> {
        val prefs = SecurePreferences(context)
        val days = getBookableDays(context, liveTicketsOverride = liveTickets)

        data class Key(val meal: MealKind, val restaurant: String)
        val grouped = linkedMapOf<Key, MutableList<BookableDayInfo>>()

        for (day in days) {
            if (day.pendingMeals.isEmpty()) continue

            // Worker-day ownership rule (applies to scheduled/notification carry-over runs,
            // NOT manual Home "Book Now" where the user explicitly asks to book all available days!)
            if (respectWorkerOwnership && hasWorkerDayBeforeOffset(prefs, day.offsetFromToday)) {
                continue
            }

            val targetCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, day.offsetFromToday) }
            for (meal in day.pendingMeals) {
                val primaryRestaurant = when (meal) {
                    MealKind.BREAKFAST -> day.schedule.breakfastRestaurant
                    MealKind.LUNCH -> day.schedule.lunchRestaurant
                    MealKind.DINNER -> day.schedule.dinnerRestaurant
                }?.takeIf { it.isNotBlank() } ?: prefs.defaultRestaurant.trim()

                val chosenRestaurant = prefs.resolveRestaurantForDate(
                    dayOfWeek = day.dayOfWeek,
                    mealCode = meal.code,
                    primaryRestaurant = primaryRestaurant,
                    targetCal = targetCal
                )

                grouped.getOrPut(Key(meal, chosenRestaurant)) { mutableListOf() }.add(day)
            }
        }

        // Group batches consecutively by restaurant (first-seen order) so same-restaurant meals
        // (e.g. Breakfast + Dinner) run back-to-back without redundant restaurant switches.
        val restaurantOrder = linkedMapOf<String, Int>()
        return grouped.map { (key, dayList) ->
            val normRest = key.restaurant.trim().lowercase()
            val restIdx = restaurantOrder.getOrPut(normRest) { restaurantOrder.size }
            restIdx to BookingBatch(
                targetDatesIso = dayList.map { it.dateIso },
                dayNumbers = dayList.map { it.dayOfMonth },
                dayOfWeeks = dayList.map { it.dayOfWeek },
                meal = key.meal,
                restaurant = key.restaurant
            )
        }.sortedWith(compareBy({ it.first }, { it.second.meal.ordinal }))
            .map { it.second }
    }

    /**
     * Returns true if an enabled auto-worker day exists strictly between today and [dayOffset]
     * (i.e. at offset 1 .. dayOffset - 1).
     */
    fun hasWorkerDayBeforeOffset(prefs: SecurePreferences, dayOffset: Int): Boolean {
        if (dayOffset <= 1) return false
        for (w in 1 until dayOffset) {
            val workerCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, w) }
            if (com.mealbooker.app.service.BookingScheduler.getEffectiveConfigForDate(prefs, workerCal) != null) {
                return true
            }
        }
        return false
    }

    fun hasInternet(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun isGettingLate(): Boolean {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return hour >= 18
    }

    fun savePendingTodo(context: Context, reason: String) {
        val prefs = SecurePreferences(context)
        prefs.pendingTodoDate = isoFormat.format(Calendar.getInstance().time)
        prefs.pendingTodoReason = reason
    }

    fun clearPendingTodo(context: Context) {
        val prefs = SecurePreferences(context)
        prefs.pendingTodoDate = ""
        prefs.pendingTodoReason = ""
    }

    fun hasPendingTodo(context: Context): Boolean {
        val prefs = SecurePreferences(context)
        val today = isoFormat.format(Calendar.getInstance().time)
        return prefs.pendingTodoDate == today && prefs.pendingTodoReason.isNotBlank()
    }
}
