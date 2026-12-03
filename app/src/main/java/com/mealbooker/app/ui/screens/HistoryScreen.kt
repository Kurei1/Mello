package com.mealbooker.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mealbooker.app.AppStrings
import com.mealbooker.app.Localization
import com.mealbooker.app.actions.BookingBatch
import com.mealbooker.app.actions.MealKind
import com.mealbooker.app.data.db.AppDatabase
import com.mealbooker.app.data.model.BookingLog
import com.mealbooker.app.data.pref.ProgresDataFormatter
import com.mealbooker.app.data.pref.SecurePreferences
import com.mealbooker.app.service.BookingScheduler
import com.mealbooker.app.service.CalibrationStore
import com.mealbooker.app.ui.MainViewModel
import com.mealbooker.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private data class DayTicketGroup(
    val ddMm: String,           // e.g. "19/11"
    val displayTitle: String,   // e.g. "الخميس • 19/11"
    val tickets: List<BookingLog>,
    val bookableDateIso: String?,
    val bookableDayOfMonth: Int?,
    val bookableDayOfWeek: Int?,
    val isToday: Boolean,
    val missingMeals: List<MealKind>
)

@Composable
fun HistoryScreen(mainViewModel: MainViewModel) {
    val context = LocalContext.current
    val prefs = remember { SecurePreferences(context) }
    val calibrationStore = remember { CalibrationStore(context) }
    val colors = MaterialTheme.colorScheme

    val strings: AppStrings = remember(prefs.appLanguage) {
        Localization.getStrings(prefs.appLanguage)
    }
    val fmtVersion = ProgresDataFormatter.version
    val progresLangRestaurants = remember(fmtVersion) { prefs.progresLangRestaurants }
    val progresLangMeals = remember(fmtVersion) { prefs.progresLangMeals }
    val progresLangDays = remember(fmtVersion) { prefs.progresLangDays }
    val dayDisplayStrings: AppStrings = remember(progresLangDays) {
        Localization.getStrings(progresLangDays)
    }

    val colorVersion = TicketColorPresets.version
    val breakfastPreset = remember(colorVersion) { TicketColorPresets.byId(prefs.breakfastColorId, "amber") }
    val lunchPreset = remember(colorVersion) { TicketColorPresets.byId(prefs.lunchColorId, "rose") }
    val dinnerPreset = remember(colorVersion) { TicketColorPresets.byId(prefs.dinnerColorId, "indigo") }

    val tickets by mainViewModel.activeTickets.collectAsState()
    val cachedRestaurants = remember(calibrationStore.cachedRestaurantsOrdered) {
        calibrationStore.cachedRestaurantsOrdered
    }

    val dayGroups = remember(tickets, dayDisplayStrings) {
        groupTicketsByDay(tickets, dayDisplayStrings)
    }

    // State for missing-meal or change-reservation restaurant picker sheet
    var pendingQuickBook by remember { mutableStateOf<Triple<DayTicketGroup, MealKind, String>?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
    ) {
        // Header: My Reservations + Confirmed Tickets Count Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                strings.history,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 18.sp,
                color = colors.onBackground
            )

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tickets.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(EmeraldSubtle)
                            .border(BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.4f)), RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            "${tickets.size} ${strings.ticketsCountLabel}",
                            color = EmeraldLight,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    IconButton(
                        onClick = { mainViewModel.clearAllLogs() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Clear Tickets",
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (dayGroups.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 60.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ConfirmationNumber,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        strings.noLogsYet,
                        color = colors.onSurfaceVariant,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                dayGroups.forEach { group ->
                    item(key = "header_${group.ddMm}", contentType = "header") {
                        Text(
                            text = group.displayTitle,
                            color = EmeraldLight,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp, bottom = 2.dp)
                        )
                    }

                    items(group.tickets, key = { it.id }, contentType = { "ticket" }) { ticket ->
                        val isEditableDay = !group.isToday &&
                            group.bookableDateIso != null &&
                            group.bookableDayOfMonth != null &&
                            group.bookableDayOfWeek != null
                        val ticketMealKind = when {
                            ticket.mealType.lowercase().let { it.contains("فطور") || it.contains("breakfast") || it.contains("petit") } -> MealKind.BREAKFAST
                            ticket.mealType.lowercase().let { it.contains("عشاء") || it.contains("dinner") || it.contains("dîner") } -> MealKind.DINNER
                            else -> MealKind.LUNCH
                        }
                        MealTicketCard(
                            ticket = ticket,
                            dateLabel = group.displayTitle,
                            confirmedLabel = strings.confirmedBadge,
                            defaultRestaurantLabel = strings.noRestaurantSet,
                            changeReservationLabel = strings.changeReservationBtn,
                            mealDisplayLang = progresLangMeals,
                            restaurantDisplayLang = progresLangRestaurants,
                            breakfastPreset = breakfastPreset,
                            lunchPreset = lunchPreset,
                            dinnerPreset = dinnerPreset,
                            onChangeReservation = if (isEditableDay) {
                                {
                                    if (prefs.studentId.isBlank() || prefs.password.isBlank()) {
                                        Toast.makeText(context, strings.missingCredentialsAlert, Toast.LENGTH_LONG).show()
                                    } else {
                                        pendingQuickBook = Triple(
                                            group,
                                            ticketMealKind,
                                            ticket.restaurant.ifBlank { prefs.defaultRestaurant }
                                        )
                                    }
                                }
                            } else null
                        )
                    }

                    // Show quick-book buttons for missing meals ONLY if today != the booking day
                    if (!group.isToday && group.bookableDateIso != null && group.bookableDayOfMonth != null && group.bookableDayOfWeek != null && group.missingMeals.isNotEmpty()) {
                        item(key = "missing_${group.ddMm}") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                group.missingMeals.forEach { missing ->
                                    val mealLabel = ProgresDataFormatter.formatMeal(missing, progresLangMeals)
                                    val emoji = when (missing) {
                                        MealKind.BREAKFAST -> "☕"
                                        MealKind.LUNCH -> "🍔"
                                        MealKind.DINNER -> "🌙"
                                    }
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(colors.surface)
                                            .border(BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.5f)), RoundedCornerShape(12.dp))
                                            .clickable {
                                                if (prefs.studentId.isBlank() || prefs.password.isBlank()) {
                                                    Toast.makeText(context, strings.missingCredentialsAlert, Toast.LENGTH_LONG).show()
                                                } else {
                                                    pendingQuickBook = Triple(group, missing, prefs.defaultRestaurant)
                                                }
                                            }
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = null,
                                            tint = EmeraldLight,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "$emoji ${strings.bookMealPrefix} $mealLabel",
                                            color = EmeraldLight,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val quickTarget = pendingQuickBook
    if (quickTarget != null) {
        val (group, meal, initialRestaurant) = quickTarget
        val mealTitle = ProgresDataFormatter.formatMeal(meal, progresLangMeals)
        RestaurantPickerSheet(
            title = "${strings.bookMealPrefix} $mealTitle (${group.displayTitle})",
            currentSelection = initialRestaurant,
            defaultLabel = strings.noRestaurantSet,
            emptyHint = strings.recordActionsDesc,
            restaurants = cachedRestaurants,
            displayLang = progresLangRestaurants,
            isRtl = strings.isRtl,
            colors = colors,
            onSelect = { selected ->
                pendingQuickBook = null
                val dateIso = group.bookableDateIso ?: return@RestaurantPickerSheet
                val dayNum = group.bookableDayOfMonth ?: return@RestaurantPickerSheet
                val dayOfWeek = group.bookableDayOfWeek ?: return@RestaurantPickerSheet
                val restaurant = selected.ifBlank { prefs.defaultRestaurant }
                val batch = BookingBatch(
                    targetDatesIso = listOf(dateIso),
                    dayNumbers = listOf(dayNum),
                    dayOfWeeks = listOf(dayOfWeek),
                    meal = meal,
                    restaurant = restaurant
                )
                Toast.makeText(context, strings.openingProgres, Toast.LENGTH_SHORT).show()
                BookingScheduler.triggerSingleMealBooking(context, batch)
            },
            onDismiss = { pendingQuickBook = null }
        )
    }
}

private val ISO_DATE_REGEX = Regex("""(\d{4})-(\d{2})-(\d{2})""")
private val DAY_NUM_REGEX = Regex("""\b(\d{1,2})\b""")

private val ARABIC_MONTH_MAP = mapOf(
    "جانفي" to 1, "يناير" to 1,
    "فيفري" to 2, "فبراير" to 2,
    "مارس" to 3,
    "أفريل" to 4, "إبريل" to 4, "أبريل" to 4,
    "ماي" to 5, "مايو" to 5,
    "جوان" to 6, "يونيو" to 6,
    "جويلية" to 7, "يوليو" to 7,
    "أوت" to 8, "أغسطس" to 8,
    "سبتمبر" to 9,
    "أكتوبر" to 10,
    "نوفمبر" to 11,
    "ديسمبر" to 12
)

private fun parseTicketCalendar(rawDate: String): Calendar? {
    val today = Calendar.getInstance()
    val isoMatch = ISO_DATE_REGEX.find(rawDate)
    if (isoMatch != null) {
        val y = isoMatch.groupValues[1].toIntOrNull() ?: return null
        val m = isoMatch.groupValues[2].toIntOrNull() ?: return null
        val d = isoMatch.groupValues[3].toIntOrNull() ?: return null
        return Calendar.getInstance().apply {
            set(y, m - 1, d, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }
    val dayNum = DAY_NUM_REGEX.find(rawDate)?.groupValues?.get(1)?.toIntOrNull()
    val monthNum = ARABIC_MONTH_MAP.entries.firstOrNull { rawDate.contains(it.key) }?.value
    if (dayNum != null && monthNum != null) {
        val curMonth = today.get(Calendar.MONTH) + 1
        var year = today.get(Calendar.YEAR)
        if (curMonth == 12 && monthNum == 1) year += 1
        else if (curMonth == 1 && monthNum == 12) year -= 1
        return Calendar.getInstance().apply {
            set(year, monthNum - 1, dayNum, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }
    return null
}

private fun partitionExpiredTickets(tickets: List<BookingLog>): Pair<List<BookingLog>, List<Long>> {
    val todayStart = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val active = mutableListOf<BookingLog>()
    val expiredIds = mutableListOf<Long>()
    for (t in tickets) {
        val cal = parseTicketCalendar(t.targetDate)
        if (cal != null && cal.before(todayStart)) {
            expiredIds.add(t.id)
        } else {
            active.add(t)
        }
    }
    return active to expiredIds
}

private fun groupTicketsByDay(tickets: List<BookingLog>, strings: AppStrings): List<DayTicketGroup> {
    val isoFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val ddMmFmt = SimpleDateFormat("dd/MM", Locale.US)
    val todayCal = Calendar.getInstance()
    val todayDdMm = ddMmFmt.format(todayCal.time)

    // Map "dd/MM" -> (iso, dom, dow) for today+1..today+3
    val bookableByDdMm = mutableMapOf<String, Triple<String, Int, Int>>()
    for (offset in 1..3) {
        val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }
        bookableByDdMm[ddMmFmt.format(c.time)] = Triple(
            isoFmt.format(c.time),
            c.get(Calendar.DAY_OF_MONTH),
            c.get(Calendar.DAY_OF_WEEK)
        )
    }

    fun extractDdMm(raw: String): String {
        val cal = parseTicketCalendar(raw)
        if (cal != null) return ddMmFmt.format(cal.time)
        return raw.take(10)
    }

    fun mealKindOf(mealType: String): MealKind {
        val m = mealType.lowercase()
        return when {
            m.contains("فطور") || m.contains("breakfast") || m.contains("petit") -> MealKind.BREAKFAST
            m.contains("عشاء") || m.contains("dinner") || m.contains("dîner") -> MealKind.DINNER
            else -> MealKind.LUNCH
        }
    }

    fun mealOrder(mealType: String): Int = when (mealKindOf(mealType)) {
        MealKind.BREAKFAST -> 0
        MealKind.LUNCH -> 1
        MealKind.DINNER -> 2
    }

    val grouped = linkedMapOf<String, MutableList<BookingLog>>()
    for (t in tickets) {
        val key = extractDdMm(t.targetDate)
        grouped.getOrPut(key) { mutableListOf() }.add(t)
    }

    fun formatReadableDay(ddMm: String, fallback: String): String {
        val parts = ddMm.split("/")
        if (parts.size == 2) {
            val d = parts[0].toIntOrNull()
            val m = parts[1].toIntOrNull()
            if (d != null && m != null && m in 1..12) {
                val cal = Calendar.getInstance().apply {
                    set(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.MONTH, m - 1)
                    set(Calendar.DAY_OF_MONTH, d)
                }
                val dName = strings.days.getOrElse(cal.get(Calendar.DAY_OF_WEEK) - 1) { "" }
                val mName = strings.months.getOrElse(m - 1) { "" }
                if (dName.isNotBlank() && mName.isNotBlank()) {
                    return "$dName $d $mName"
                }
            }
        }
        return fallback
    }

    return grouped.entries
        .sortedBy { (_, list) -> parseTicketCalendar(list.first().targetDate)?.timeInMillis ?: Long.MAX_VALUE }
        .map { (ddMm, list) ->
            val sortedTickets = list.sortedBy { mealOrder(it.mealType) }
            val rawDate = sortedTickets.first().targetDate
            val bookable = bookableByDdMm[ddMm]
            val dayName = formatReadableDay(ddMm, rawDate)
            val presentMeals = sortedTickets.map { mealKindOf(it.mealType) }.toSet()
            val missing = listOf(MealKind.BREAKFAST, MealKind.LUNCH, MealKind.DINNER).filter { it !in presentMeals }

            DayTicketGroup(
                ddMm = ddMm,
                displayTitle = dayName,
                tickets = sortedTickets,
                bookableDateIso = bookable?.first,
                bookableDayOfMonth = bookable?.second,
                bookableDayOfWeek = bookable?.third,
                isToday = ddMm == todayDdMm,
                missingMeals = missing
            )
        }
}

private data class TicketStyle(
    val emoji: String,
    val gradStart: Color,
    val gradEnd: Color
)

@Composable
private fun MealTicketCard(
    ticket: BookingLog,
    dateLabel: String,
    confirmedLabel: String,
    defaultRestaurantLabel: String,
    changeReservationLabel: String,
    mealDisplayLang: String = "ar",
    restaurantDisplayLang: String = "ar",
    breakfastPreset: TicketColorPreset,
    lunchPreset: TicketColorPreset,
    dinnerPreset: TicketColorPreset,
    onChangeReservation: (() -> Unit)? = null
) {
    val mealLower = ticket.mealType.lowercase()
    val style = when {
        mealLower.contains("فطور") || mealLower.contains("breakfast") || mealLower.contains("petit") ->
            TicketStyle("☕", breakfastPreset.gradStart, breakfastPreset.gradEnd)
        mealLower.contains("عشاء") || mealLower.contains("dinner") || mealLower.contains("dîner") ->
            TicketStyle("🌙", dinnerPreset.gradStart, dinnerPreset.gradEnd)
        else ->
            TicketStyle("🍔", lunchPreset.gradStart, lunchPreset.gradEnd)
    }

    // Parse "TICKET:<code>|<directorate>" if mirrored from PROGRES
    val rawDetails = ticket.details
    val directorate = if (rawDetails.startsWith("TICKET:")) {
        rawDetails.removePrefix("TICKET:").split("|", limit = 2).getOrElse(1) { "" }
    } else {
        ""
    }

    val cardBrush = remember(style.gradStart, style.gradEnd) {
        Brush.linearGradient(colors = listOf(style.gradStart, style.gradEnd))
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBrush)
            .padding(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // #19 Rounded Icon Box
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Color.White.copy(alpha = 0.20f))
                        .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)), RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(style.emoji, fontSize = 21.sp)
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = ProgresDataFormatter.formatMeal(ticket.mealType, mealDisplayLang),
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp
                        )

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.22f))
                                .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.30f)), RoundedCornerShape(50))
                                .padding(horizontal = 9.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = confirmedLabel,
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(3.dp))

                    Text(
                        text = ticket.restaurant.takeIf { it.isNotBlank() }
                            ?.let { ProgresDataFormatter.formatRestaurantOrDirectorate(it, restaurantDisplayLang) }
                            ?: defaultRestaurantLabel,
                        color = Color.White.copy(alpha = 0.94f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (directorate.isNotBlank()) {
                        Text(
                            text = ProgresDataFormatter.formatRestaurantOrDirectorate(directorate, restaurantDisplayLang),
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.18f), thickness = 1.dp)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = dateLabel,
                    color = Color.White.copy(alpha = 0.90f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
                if (onChangeReservation != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.22f))
                            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.38f)), RoundedCornerShape(50))
                            .clickable(onClick = onChangeReservation)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = changeReservationLabel,
                            color = Color.White,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
