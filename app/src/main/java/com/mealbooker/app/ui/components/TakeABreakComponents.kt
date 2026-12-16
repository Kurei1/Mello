package com.mealbooker.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mealbooker.app.data.pref.SecurePreferences
import com.mealbooker.app.service.BookingScheduler
import com.mealbooker.app.ui.theme.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val OrangeBreak = Color(0xFFF59E0B)

fun formatBreakDateLocalized(isoDate: String, langCode: String): String {
    val parsed = runCatching { LocalDate.parse(isoDate.trim()) }.getOrNull() ?: return isoDate
    val locale = when (langCode) {
        "ar" -> Locale("ar")
        "fr" -> Locale.FRENCH
        else -> Locale.ENGLISH
    }
    val pattern = when (langCode) {
        "ar" -> "EEEE، d MMMM yyyy"
        "fr" -> "EEE d MMM yyyy"
        else -> "EEE, MMM d, yyyy"
    }
    return parsed.format(DateTimeFormatter.ofPattern(pattern, locale))
}

@Composable
fun TakeABreakCard(
    prefs: SecurePreferences,
    langCode: String,
    colors: ColorScheme,
    onBreakChanged: () -> Unit = {}
) {
    val context = LocalContext.current
    val observedBreakUntil by prefs.observeBreakUntilDateIso().collectAsState()
    val breakUntilIso = observedBreakUntil ?: prefs.breakUntilDateIso
    var showDialog by remember { mutableStateOf(false) }

    val isOnBreak = remember(breakUntilIso) {
        SecurePreferences.isBreakActiveOnDate(breakUntilIso)
    }
    val daysLeft = remember(breakUntilIso) {
        SecurePreferences.daysUntilBreakEnds(breakUntilIso)
    }

    val titleText = if (isOnBreak) {
        when (langCode) {
            "ar" -> "في استراحة حتى ${formatBreakDateLocalized(breakUntilIso, langCode)}"
            "fr" -> "En pause jusqu'au ${formatBreakDateLocalized(breakUntilIso, langCode)}"
            else -> "On a Break until ${formatBreakDateLocalized(breakUntilIso, langCode)}"
        }
    } else {
        when (langCode) {
            "ar" -> "أخذ استراحة"
            "fr" -> "Prendre une pause"
            else -> "Take a Break"
        }
    }

    val subtitleText = if (isOnBreak) {
        when (langCode) {
            "ar" -> "متبقي $daysLeft يوم • جميع الحجوزات والتنبيهات متوقفة مؤقتاً"
            "fr" -> "$daysLeft jour(s) restant(s) • Réservations et alertes en pause"
            else -> "$daysLeft day(s) left • All bookings & alerts paused"
        }
    } else {
        when (langCode) {
            "ar" -> "إيقاف جميع الحجوزات والإشعارات مؤقتاً أثناء العطل"
            "fr" -> "Mettre en pause réservations et notifications pendant les vacances"
            else -> "Pause all bookings & notifications during holidays"
        }
    }

    val endBreakLabel = when (langCode) {
        "ar" -> "إنهاء الاستراحة"
        "fr" -> "Terminer"
        else -> "End Break"
    }

    val cardBg = if (isOnBreak) OrangeBreak.copy(alpha = 0.12f) else colors.surface
    val cardBorder = if (isOnBreak) OrangeBreak.copy(alpha = 0.55f) else colors.outline

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(cardBg)
            .border(BorderStroke(1.dp, cardBorder), RoundedCornerShape(12.dp))
            .clickable { showDialog = true }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isOnBreak) Icons.Default.EventAvailable else Icons.Default.PauseCircleOutline,
                contentDescription = null,
                tint = if (isOnBreak) OrangeBreak else BlueLight,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = titleText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitleText,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = if (isOnBreak) OrangeBreak else colors.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (isOnBreak) {
            OutlinedButton(
                onClick = {
                    BookingScheduler.endBreakEarly(context)
                    onBreakChanged()
                },
                border = BorderStroke(1.dp, OrangeBreak.copy(alpha = 0.65f)),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(30.dp)
            ) {
                Text(endBreakLabel, fontSize = 11.sp, color = OrangeBreak, fontWeight = FontWeight.SemiBold)
            }
        } else {
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }

    if (showDialog) {
        TakeABreakDialog(
            initialDateIso = if (isOnBreak) breakUntilIso else SecurePreferences.addDaysIso(7),
            isCurrentlyOnBreak = isOnBreak,
            langCode = langCode,
            colors = colors,
            onConfirm = { chosenIso ->
                BookingScheduler.startBreak(context, chosenIso)
                showDialog = false
                onBreakChanged()
            },
            onEndBreak = {
                BookingScheduler.endBreakEarly(context)
                showDialog = false
                onBreakChanged()
            },
            onDismiss = { showDialog = false }
        )
    }
}

@Composable
fun TakeABreakDialog(
    initialDateIso: String,
    isCurrentlyOnBreak: Boolean,
    langCode: String,
    colors: ColorScheme,
    onConfirm: (String) -> Unit,
    onEndBreak: () -> Unit,
    onDismiss: () -> Unit
) {
    val today = remember { LocalDate.now() }
    val minDate = remember(today) { today.plusDays(1) }
    val parsedInitial = remember(initialDateIso, minDate) {
        val p = runCatching { LocalDate.parse(initialDateIso) }.getOrNull()
        if (p != null && !p.isBefore(minDate)) p else today.plusDays(7)
    }

    var selectedDate by remember { mutableStateOf(parsedInitial) }
    val years = remember(today) { listOf(today.year, today.year + 1, today.year + 2) }

    val locale = remember(langCode) {
        when (langCode) {
            "ar" -> Locale("ar")
            "fr" -> Locale.FRENCH
            else -> Locale.ENGLISH
        }
    }
    val monthNames = remember(locale) {
        (1..12).map { m ->
            LocalDate.of(2026, m, 1).format(DateTimeFormatter.ofPattern("MMM", locale))
        }
    }
    val maxDayInMonth = remember(selectedDate.year, selectedDate.monthValue) {
        YearMonth.of(selectedDate.year, selectedDate.monthValue).lengthOfMonth()
    }
    val dayItems = remember(maxDayInMonth) { (1..maxDayInMonth).map { it.toString().padStart(2, '0') } }
    val yearItems = remember(years) { years.map { it.toString() } }

    fun updateDate(year: Int = selectedDate.year, month: Int = selectedDate.monthValue, day: Int = selectedDate.dayOfMonth) {
        val clampedYear = year.coerceIn(years.first(), years.last())
        val clampedMonth = month.coerceIn(1, 12)
        val maxDay = YearMonth.of(clampedYear, clampedMonth).lengthOfMonth()
        val candidate = LocalDate.of(clampedYear, clampedMonth, day.coerceIn(1, maxDay))
        selectedDate = if (candidate.isBefore(minDate)) minDate else candidate
    }

    val selectedDaysCount = ChronoUnit.DAYS.between(today, selectedDate).toInt().coerceAtLeast(1)

    val title = when (langCode) {
        "ar" -> "أخذ استراحة"
        "fr" -> "Prendre une pause"
        else -> "Take a Break"
    }
    val subtitle = when (langCode) {
        "ar" -> "اختر مدة الإجازة أو حدد يوم العودة:"
        "fr" -> "Choisissez une durée ou votre date de retour :"
        else -> "Pick a break duration or scroll to choose your return date:"
    }
    val dayHeader = when (langCode) { "ar" -> "اليوم"; "fr" -> "Jour"; else -> "Day" }
    val monthHeader = when (langCode) { "ar" -> "الشهر"; "fr" -> "Mois"; else -> "Month" }
    val yearHeader = when (langCode) { "ar" -> "السنة"; "fr" -> "Année"; else -> "Year" }
    val confirmLabel = when (langCode) { "ar" -> "بدء الاستراحة"; "fr" -> "Activer"; else -> "Start Break" }
    val cancelLabel = when (langCode) { "ar" -> "إلغاء"; "fr" -> "Annuler"; else -> "Cancel" }
    val endLabel = when (langCode) { "ar" -> "إنهاء الاستراحة مبكراً"; "fr" -> "Arrêter la pause"; else -> "End Break Early" }

    val previewText = when (langCode) {
        "ar" -> "العودة يوم ${formatBreakDateLocalized(selectedDate.toString(), langCode)} ($selectedDaysCount يوم)"
        "fr" -> "Retour le ${formatBreakDateLocalized(selectedDate.toString(), langCode)} ($selectedDaysCount j)"
        else -> "Back on ${formatBreakDateLocalized(selectedDate.toString(), langCode)} ($selectedDaysCount days)"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = colors.surface,
            border = BorderStroke(1.dp, colors.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.PauseCircleOutline, contentDescription = null, tint = OrangeBreak, modifier = Modifier.size(22.dp))
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = colors.onSurface)
                }

                Text(subtitle, fontSize = 12.sp, color = colors.onSurfaceVariant, lineHeight = 16.sp)

                // Quick duration chips: 7 / 15 / 30 days
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(7, 15, 30).forEach { days ->
                        val chipTarget = today.plusDays(days.toLong())
                        val isSelected = selectedDate == chipTarget
                        val chipText = when (langCode) {
                            "ar" -> "$days يوم"
                            "fr" -> "$days jours"
                            else -> "$days days"
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSelected) BluePrimary.copy(alpha = 0.22f) else colors.background)
                                .border(
                                    BorderStroke(1.dp, if (isSelected) BlueAccent else colors.outline),
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { selectedDate = chipTarget }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = chipText,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) BlueLight else colors.onSurface
                            )
                        }
                    }
                }

                // 3-Column Scrollable Wheel Date Picker (Day | Month | Year)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.background)
                        .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(14.dp))
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WheelColumn(
                        header = dayHeader,
                        items = dayItems,
                        selectedIndex = (selectedDate.dayOfMonth - 1).coerceIn(0, dayItems.lastIndex),
                        onSelectIndex = { idx -> updateDate(day = idx + 1) },
                        colors = colors,
                        modifier = Modifier.weight(0.9f)
                    )
                    WheelColumn(
                        header = monthHeader,
                        items = monthNames,
                        selectedIndex = (selectedDate.monthValue - 1).coerceIn(0, 11),
                        onSelectIndex = { idx -> updateDate(month = idx + 1) },
                        colors = colors,
                        modifier = Modifier.weight(1.2f)
                    )
                    WheelColumn(
                        header = yearHeader,
                        items = yearItems,
                        selectedIndex = years.indexOf(selectedDate.year).coerceAtLeast(0),
                        onSelectIndex = { idx -> updateDate(year = years[idx]) },
                        colors = colors,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Live summary of return date & duration
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(OrangeBreak.copy(alpha = 0.12f))
                        .border(BorderStroke(1.dp, OrangeBreak.copy(alpha = 0.35f)), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = previewText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = OrangeBreak,
                        textAlign = TextAlign.Center
                    )
                }

                if (isCurrentlyOnBreak) {
                    OutlinedButton(
                        onClick = onEndBreak,
                        border = BorderStroke(1.dp, RedError.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth().height(40.dp)
                    ) {
                        Text(endLabel, fontSize = 12.5.sp, color = RedError, fontWeight = FontWeight.SemiBold)
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).height(42.dp)
                    ) {
                        Text(cancelLabel, fontSize = 13.sp)
                    }
                    Button(
                        onClick = { onConfirm(selectedDate.toString()) },
                        colors = ButtonDefaults.buttonColors(containerColor = BluePrimary),
                        modifier = Modifier.weight(1f).height(42.dp)
                    ) {
                        Text(confirmLabel, fontSize = 13.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun WheelColumn(
    header: String,
    items: List<String>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    colors: ColorScheme,
    modifier: Modifier = Modifier
) {
    val itemHeightDp = 40.dp
    val itemHeightPx = with(LocalDensity.current) { itemHeightDp.roundToPx() }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex.coerceIn(0, items.lastIndex))
    val flingBehavior = rememberSnapFlingBehavior(lazyListState = listState)
    val scope = rememberCoroutineScope()

    LaunchedEffect(selectedIndex, items.size) {
        val clamped = selectedIndex.coerceIn(0, items.lastIndex)
        if (!listState.isScrollInProgress && listState.firstVisibleItemIndex != clamped) {
            listState.animateScrollToItem(clamped)
        }
    }

    LaunchedEffect(listState, items.size) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .filter { !it }
            .collect {
                val raw = listState.firstVisibleItemIndex +
                    if (listState.firstVisibleItemScrollOffset >= itemHeightPx / 2) 1 else 0
                val clamped = raw.coerceIn(0, items.lastIndex)
                if (clamped != selectedIndex) {
                    onSelectIndex(clamped)
                }
                if (listState.firstVisibleItemScrollOffset != 0) {
                    listState.animateScrollToItem(clamped)
                }
            }
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(header, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurfaceVariant)
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(itemHeightDp * 3)
        ) {
            // Center highlight band
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .height(itemHeightDp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(BluePrimary.copy(alpha = 0.14f))
                    .border(BorderStroke(1.dp, BlueAccent.copy(alpha = 0.45f)), RoundedCornerShape(8.dp))
            )

            LazyColumn(
                state = listState,
                flingBehavior = flingBehavior,
                contentPadding = PaddingValues(vertical = itemHeightDp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxSize()
            ) {
                items(items.size) { idx ->
                    val isCenter = idx == selectedIndex
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(itemHeightDp)
                            .clickable {
                                scope.launch { listState.animateScrollToItem(idx) }
                                onSelectIndex(idx)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = items[idx],
                            fontSize = if (isCenter) 14.sp else 12.5.sp,
                            fontWeight = if (isCenter) FontWeight.Bold else FontWeight.Normal,
                            color = if (isCenter) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.65f),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
