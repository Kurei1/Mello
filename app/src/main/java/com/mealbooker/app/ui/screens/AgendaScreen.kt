package com.mealbooker.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mealbooker.app.AppStrings
import com.mealbooker.app.Localization
import com.mealbooker.app.actions.BookableDayInfo
import com.mealbooker.app.actions.BookingPlanner
import com.mealbooker.app.data.db.AppDatabase
import com.mealbooker.app.data.model.DaySchedule
import com.mealbooker.app.data.pref.ProgresDataFormatter
import com.mealbooker.app.data.pref.SecurePreferences
import com.mealbooker.app.service.BookingScheduler
import com.mealbooker.app.service.CalibrationOverlayService
import com.mealbooker.app.service.CalibrationStore
import com.mealbooker.app.service.NetworkRetryWorker
import com.mealbooker.app.ui.MainViewModel
import com.mealbooker.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgendaScreen(
    mainViewModel: MainViewModel,
    unreadNotifCount: Int = 0,
    onOpenNotificationsBell: () -> Unit = {},
    onNavigateAppAccess: () -> Unit,
    onNavigateScheduler: () -> Unit,
    onNavigateCredentials: () -> Unit = {},
    onOfflineBookAttempt: () -> Unit = {}
) {
    val context = LocalContext.current
    val database = remember { AppDatabase.getDatabase(context) }
    val prefs = remember { SecurePreferences(context) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    val currentLangCode = prefs.appLanguage
    val fmtVersion = ProgresDataFormatter.version
    val progresLangRestaurants = remember(fmtVersion) { prefs.progresLangRestaurants }
    val progresLangMeals = remember(fmtVersion) { prefs.progresLangMeals }
    val progresLangDays = remember(fmtVersion) { prefs.progresLangDays }
    val strings: AppStrings = remember(currentLangCode) {
        Localization.getStrings(currentLangCode)
    }
    val dayDisplayStrings: AppStrings = remember(progresLangDays) {
        Localization.getStrings(progresLangDays)
    }

    val schedules by mainViewModel.schedules.collectAsState()
    val bookableByDow by mainViewModel.bookableByDow.collectAsState()
    val todayCal = remember { java.util.Calendar.getInstance() }
    val todayDow = todayCal.get(java.util.Calendar.DAY_OF_WEEK) // 1 = Sun .. 7 = Sat
    val todayDom = todayCal.get(java.util.Calendar.DAY_OF_MONTH)
    val todayIndex = (todayDow - 1).coerceIn(0, 6)
    var selectedDayIndex by remember { mutableIntStateOf(todayIndex) }
    val dayRowState = rememberLazyListState(initialFirstVisibleItemIndex = (todayIndex - 1).coerceAtLeast(0))

    var isAccessibilityEnabled by remember {
        mutableStateOf(isAccessibilityServiceEnabled(context))
    }
    var isOverlayGranted by remember {
        mutableStateOf(Settings.canDrawOverlays(context))
    }

    // Calibration & Accessibility state - refreshed only on ON_RESUME
    val calibrationStore = remember { CalibrationStore(context) }
    var isCalibrated by remember { mutableStateOf(calibrationStore.isCalibrated) }
    var cachedRestaurants by remember { mutableStateOf(calibrationStore.cachedRestaurantsOrdered) }
    DisposableEffect(context) {
        val lifecycle = (context as? androidx.lifecycle.LifecycleOwner)?.lifecycle
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                isAccessibilityEnabled = isAccessibilityServiceEnabled(context)
                isOverlayGranted = Settings.canDrawOverlays(context)
                isCalibrated = calibrationStore.isCalibrated
                cachedRestaurants = calibrationStore.cachedRestaurantsOrdered
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    val targetDayOfWeek = selectedDayIndex + 1
    val currentDaySchedule = schedules.firstOrNull { it.dayOfWeek == targetDayOfWeek }
        ?: DaySchedule(
            dayOfWeek = targetDayOfWeek,
            dayNameEn = strings.days.getOrElse(selectedDayIndex) { "" },
            dayNameAr = "",
            bookLunch = selectedDayIndex in 1..4
        )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(modifier = Modifier.height(4.dp))

        // 0. Animated Phrases Screen + Notification Bell Row
        val phrases by com.mealbooker.app.data.update.MelloUpdateManager.scrolledPhrases.collectAsState()
        var phraseIndex by remember(phrases) { mutableIntStateOf(0) }
        val activeItem = phrases.getOrNull(phraseIndex)
        LaunchedEffect(phrases, phraseIndex) {
            if (phrases.size > 1) {
                val delayMs = ((activeItem?.showForSeconds ?: 3.8) * 1000.0).toLong().coerceAtLeast(800L)
                kotlinx.coroutines.delay(delayMs)
                phraseIndex = (phraseIndex + 1) % phrases.size
            }
        }
        val activePhrase = activeItem?.message ?: ""
        val activePhraseColor = remember(activeItem?.color, colors.onSurface) {
            when (activeItem?.color?.lowercase()) {
                "green" -> Color(0xFF34D399)
                "red" -> Color(0xFFF87171)
                "amber", "yellow", "orange" -> Color(0xFFFBBF24)
                "purple", "violet" -> Color(0xFFC084FC)
                "white" -> colors.onSurface
                else -> {
                    val raw = activeItem?.color.orEmpty()
                    if (raw.startsWith("#")) {
                        runCatching { Color(android.graphics.Color.parseColor(raw)) }.getOrDefault(BlueLight)
                    } else {
                        BlueLight
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surface)
                    .border(BorderStroke(1.dp, activePhraseColor.copy(alpha = 0.35f)), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = activePhrase,
                    transitionSpec = {
                        (slideInVertically { it / 2 } + fadeIn()).togetherWith(
                            slideOutVertically { -it / 2 } + fadeOut()
                        )
                    },
                    label = "ScrolledScreenPhrase"
                ) { phrase ->
                    Text(
                        text = phrase,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = activePhraseColor,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surface)
                    .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(14.dp))
                    .clickable { onOpenNotificationsBell() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Notifications,
                    contentDescription = "Notifications",
                    tint = if (unreadNotifCount > 0) BlueLight else colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                if (unreadNotifCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(7.dp)
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFEF4444))
                            .border(BorderStroke(1.dp, colors.surface), CircleShape)
                    )
                }
            }
        }

        // 1. Top Status Banner (Shown only when required access is missing; hidden once enabled)
        if (!isAccessibilityEnabled || !isOverlayGranted) {
            val missingTitle = if (!isAccessibilityEnabled) {
                strings.serviceInactive
            } else {
                when (currentLangCode) {
                    "ar" -> "صلاحية العرض فوق التطبيقات مطلوبة"
                    "fr" -> "Superposition d'écran requise"
                    else -> "Display Over Other Apps Required"
                }
            }
            val missingSub = if (!isAccessibilityEnabled) {
                strings.serviceTapToEnable
            } else {
                when (currentLangCode) {
                    "ar" -> "اضغط لفتح صلاحيات التطبيق وتفعيلها"
                    "fr" -> "Appuyez pour ouvrir les accès de l'application"
                    else -> "Tap to open App Access and enable it"
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(RedErrorBg)
                    .border(BorderStroke(1.dp, RedError.copy(alpha = 0.3f)), RoundedCornerShape(12.dp))
                    .clickable { onNavigateAppAccess() }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(RedError)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            missingTitle,
                            fontWeight = FontWeight.SemiBold,
                            color = RedError,
                            fontSize = 12.sp
                        )
                        Text(
                            missingSub,
                            fontSize = 11.sp,
                            color = colors.onSurfaceVariant
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // 2. Action Recorder / Screen Calibration Card — shown on Home ONLY until calibrated!
        // Once calibrated, Calibration Edit & Test live cleanly in Settings to keep Home focused.
        if (!isCalibrated) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surface)
                    .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Adjust,
                            contentDescription = null,
                            tint = BlueLight,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            strings.recordActionsTitle,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface,
                            fontSize = 14.sp
                        )
                    }

                    Text(
                        strings.recordActionsDesc,
                        fontSize = 11.sp,
                        color = colors.onSurfaceVariant,
                        lineHeight = 15.sp
                    )

                    Button(
                        onClick = {
                            if (prefs.studentId.isBlank() || prefs.password.isBlank()) {
                                Toast.makeText(context, strings.missingCredentialsAlert, Toast.LENGTH_LONG).show()
                                onNavigateCredentials()
                            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                                Toast.makeText(context, strings.permissionOverlayRequired, Toast.LENGTH_LONG).show()
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                                context.startActivity(intent)
                            } else {
                                val serviceIntent = Intent(context, CalibrationOverlayService::class.java)
                                context.startService(serviceIntent)
                                Toast.makeText(context, strings.recorderStartedToast, Toast.LENGTH_LONG).show()

                                val launchIntent = context.packageManager.getLaunchIntentForPackage("app.progres.webetu")
                                    ?: Intent(Intent.ACTION_MAIN).apply {
                                        component = android.content.ComponentName("app.progres.webetu", "app.progres.webetu.MainActivity")
                                        addCategory(Intent.CATEGORY_LAUNCHER)
                                    }
                                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                                try {
                                    context.startActivity(launchIntent)
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF1E293B)
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().height(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.TouchApp,
                            contentDescription = null,
                            tint = BlueLight,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            strings.startRecorderBtn,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // 3. Hero Action Button (Auto-Book Now)
        val hasCredentials = prefs.studentId.isNotBlank() && prefs.password.isNotBlank()
        val buttonGradient = if (hasCredentials) {
            Brush.horizontalGradient(colors = listOf(BluePrimary, BlueTransport))
        } else {
            Brush.horizontalGradient(colors = listOf(Color(0xFF1E293B), Color(0xFF1E293B)))
        }
        val buttonTextColor = if (hasCredentials) Color.White else Color(0xFF64748B)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(buttonGradient)
                .clickable {
                    if (!hasCredentials) {
                        Toast.makeText(context, strings.missingCredentialsAlert, Toast.LENGTH_LONG).show()
                    } else if (!BookingPlanner.hasInternet(context)) {
                        onOfflineBookAttempt()
                        scope.launch(Dispatchers.IO) {
                            val plan = BookingPlanner.buildBookingPlan(context, respectWorkerOwnership = false)
                            if (plan.isNotEmpty()) {
                                BookingPlanner.savePendingTodo(context, "offline_on_manual_trigger")
                                NetworkRetryWorker.enqueueWhenConnected(context)
                            }
                        }
                    } else {
                        scope.launch(Dispatchers.IO) {
                            val plan = BookingPlanner.buildBookingPlan(context, respectWorkerOwnership = false)
                            withContext(Dispatchers.Main) {
                                if (plan.isEmpty()) {
                                    Toast.makeText(context, strings.noPendingBookingsToast, Toast.LENGTH_LONG).show()
                                } else {
                                    Toast.makeText(context, strings.openingProgres, Toast.LENGTH_SHORT).show()
                                    BookingScheduler.triggerNow(context, isManual = true, bookAllAvailableDays = true)
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = buttonTextColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    strings.autoBookNow,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = buttonTextColor
                )
            }
        }

        // 3b. Big, unmistakable Next Auto-Book status banner (between Book Now and Manage Scheduler)
        val appLang = prefs.appLanguage
        val observedBreakUntil by prefs.observeBreakUntilDateIso().collectAsState()
        val breakUntilIso = observedBreakUntil ?: prefs.breakUntilDateIso
        val breakActive = SecurePreferences.isBreakActiveOnDate(breakUntilIso)
        val nextAutoBook = BookingScheduler.getNextScheduledAutoBook(prefs)
        val nextDayName = nextAutoBook?.let { (dow, _, _) -> localizedDayName(dow, appLang) }
        val nextTimeStr = nextAutoBook?.let { (_, h, m) -> String.format(Locale.US, "%02d:%02d", h, m) }

        if (breakActive) {
            val breakDateFormatted = com.mealbooker.app.ui.components.formatBreakDateLocalized(breakUntilIso, appLang)
            val daysLeft = SecurePreferences.daysUntilBreakEnds(breakUntilIso)
            val breakTitle = when (appLang) {
                "ar" -> "في استراحة حتى $breakDateFormatted"
                "fr" -> "En pause jusqu'au $breakDateFormatted"
                else -> "On a Break until $breakDateFormatted"
            }
            val breakSub = when (appLang) {
                "ar" -> "متبقي $daysLeft يوم • الحجز التلقائي والإشعارات متوقفة"
                "fr" -> "$daysLeft jour(s) restant(s) • Réservations et alertes en pause"
                else -> "$daysLeft day(s) left • Auto-booking & notifications paused"
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFFF59E0B).copy(alpha = 0.14f))
                    .border(BorderStroke(1.5.dp, Color(0xFFF59E0B).copy(alpha = 0.55f)), RoundedCornerShape(14.dp))
                    .clickable { onNavigateScheduler() }
                    .padding(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.EventAvailable,
                            contentDescription = null,
                            tint = Color(0xFFF59E0B),
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = breakTitle,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.5.sp,
                            color = colors.onSurface,
                            lineHeight = 21.sp
                        )
                    }
                    Text(
                        text = breakSub,
                        fontSize = 11.5.sp,
                        color = Color(0xFFF59E0B),
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        } else if (nextAutoBook != null && nextDayName != null && nextTimeStr != null) {
            val headline = when (appLang) {
                "ar" -> "الحجز التلقائي القادم: $nextDayName على $nextTimeStr"
                "fr" -> "Prochaine réservation auto : $nextDayName à $nextTimeStr"
                else -> "Next auto-book: $nextDayName at $nextTimeStr"
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(EmeraldLight.copy(alpha = 0.12f))
                    .border(BorderStroke(1.2.dp, EmeraldLight.copy(alpha = 0.45f)), RoundedCornerShape(14.dp))
                    .clickable { onNavigateScheduler() }
                    .padding(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.EventAvailable,
                            contentDescription = null,
                            tint = EmeraldLight,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = headline,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.5.sp,
                            color = colors.onSurface,
                            lineHeight = 22.sp
                        )
                    }
                    if (prefs.terminateAutoAssistant) {
                        Text(
                            text = when (appLang) {
                                "ar" -> "ملاحظة: المساعد التلقائي متوقف — ستصلك التذكيرات فقط"
                                "fr" -> "Note : Assistant auto en pause — rappels uniquement"
                                else -> "Note: Auto-assistant is paused — reminders only"
                            },
                            fontSize = 11.5.sp,
                            color = OrangeMeal,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        } else {
            val noDayTitle = when (appLang) {
                "ar" -> "لم يتم تحديد أي يوم للحجز التلقائي"
                "fr" -> "Aucun jour défini pour la réservation auto"
                else -> "No day is set for auto-book"
            }
            val noDaySub = when (appLang) {
                "ar" -> "يمكنك تحديد يوم من الزر بالأسفل ↓"
                "fr" -> "Vous pouvez en définir un depuis le bouton ci-dessous ↓"
                else -> "You can set one from the button below ↓"
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(OrangeMeal.copy(alpha = 0.16f))
                    .border(BorderStroke(2.dp, OrangeMeal), RoundedCornerShape(14.dp))
                    .clickable { onNavigateScheduler() }
                    .padding(horizontal = 16.dp, vertical = 15.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = OrangeMeal,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = noDayTitle,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 17.sp,
                            color = colors.onSurface,
                            lineHeight = 22.sp
                        )
                    }
                    Text(
                        text = noDaySub,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        color = OrangeMeal
                    )
                }
            }
        }

        // 4. Manage Scheduler Action Button
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(12.dp))
                .clickable { onNavigateScheduler() }
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = BlueLight,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        strings.manageScheduler,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface
                    )
                }
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // 5. Header Row: "WEEKLY MEAL SCHEDULE" and Day Badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                strings.weeklySchedule.uppercase(),
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                letterSpacing = 0.8.sp,
                color = colors.onSurfaceVariant
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(BlueSubtle)
                    .border(BorderStroke(1.dp, BlueAccent.copy(alpha = 0.45f)), RoundedCornerShape(20.dp))
                    .padding(horizontal = 10.dp, vertical = 2.dp)
            ) {
                Text(
                    dayDisplayStrings.days.getOrElse(selectedDayIndex) { "" },
                    color = BlueLight,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // 6. Horizontal Day Selector Tabs (Red = Today / unbookable, Yellow = Tomorrow / before 12AM, Green = +2/+3 safe, Normal = rest)
        LazyRow(
            state = dayRowState,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            itemsIndexed(dayDisplayStrings.daysShort) { index, shortDayName ->
                val isSelected = index == selectedDayIndex
                val dayNumber = index + 1
                val isToday = dayNumber == todayDow
                val bookableInfo = bookableByDow[dayNumber]
                val isTomorrowUrgent = bookableInfo?.offsetFromToday == 1
                val isSafeBookable = bookableInfo != null && bookableInfo.offsetFromToday in 2..3
                val allBookedForDay = bookableInfo != null &&
                    bookableInfo.bookedMeals.isNotEmpty() &&
                    bookableInfo.pendingMeals.isEmpty()
                val scheduleForDay = schedules.firstOrNull { it.dayOfWeek == dayNumber }
                val hasAnyActiveMeal = scheduleForDay?.let { it.bookBreakfast || it.bookLunch || it.bookDinner } ?: (index in 1..4)

                val bgColor = when {
                    isToday && isSelected -> Color(0xFFDC2626)
                    isToday -> Color(0xFFEF4444).copy(alpha = 0.18f)
                    isTomorrowUrgent && isSelected -> Color(0xFFD97706)
                    isTomorrowUrgent -> Color(0xFFF59E0B).copy(alpha = 0.20f)
                    isSafeBookable && isSelected -> Color(0xFF059669)
                    isSafeBookable -> EmeraldSubtle
                    isSelected -> colors.surfaceVariant
                    else -> colors.surface
                }

                val borderColor = when {
                    isToday && isSelected -> Color(0xFFFCA5A5)
                    isToday -> Color(0xFFEF4444)
                    isTomorrowUrgent && isSelected -> Color(0xFFFDE68A)
                    isTomorrowUrgent -> Color(0xFFF59E0B)
                    isSafeBookable && isSelected -> EmeraldLight
                    isSafeBookable -> EmeraldAccent.copy(alpha = 0.8f)
                    isSelected -> colors.onSurface.copy(alpha = 0.7f)
                    else -> colors.outline
                }

                val labelColor = when {
                    isSelected && (isToday || isTomorrowUrgent || isSafeBookable) -> Color.White
                    isToday -> Color(0xFFF87171)
                    isTomorrowUrgent -> Color(0xFFFBBF24)
                    isSafeBookable -> EmeraldLight
                    else -> colors.onSurface
                }

                val dotColor = when {
                    !hasAnyActiveMeal -> Color.Transparent
                    isSelected && (isToday || isTomorrowUrgent || isSafeBookable) -> Color.White
                    isToday -> Color(0xFFF87171)
                    isTomorrowUrgent -> Color(0xFFFBBF24)
                    else -> EmeraldAccent
                }

                Box(
                    modifier = Modifier
                        .width(50.dp)
                        .height(58.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(bgColor)
                        .border(
                            BorderStroke(
                                if (isSelected || isToday || isTomorrowUrgent || isSafeBookable) 1.5.dp else 1.dp,
                                borderColor
                            ),
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { selectedDayIndex = index },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            shortDayName,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = labelColor
                        )
                        val dateBadge = when {
                            isToday -> "$todayDom"
                            bookableInfo != null -> if (allBookedForDay) "${bookableInfo.dayOfMonth}✓" else "${bookableInfo.dayOfMonth}"
                            else -> null
                        }
                        if (dateBadge != null) {
                            Text(
                                text = dateBadge,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = labelColor.copy(alpha = 0.9f)
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                    }
                }
            }
        }

        // 7. Meals under the chosen day
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Breakfast
            MealConfigCard(
                dayOfWeek = currentDaySchedule.dayOfWeek,
                mealCode = "breakfast",
                mealTitle = ProgresDataFormatter.formatMeal(com.mealbooker.app.actions.MealKind.BREAKFAST, progresLangMeals),
                emojiIcon = "☕",
                isEnabled = currentDaySchedule.bookBreakfast,
                diningHallLabel = strings.diningHall,
                restaurantName = currentDaySchedule.breakfastRestaurant?.takeIf { it.isNotBlank() } ?: strings.noRestaurantSet,
                restaurants = cachedRestaurants,
                restaurantDisplayLang = progresLangRestaurants,
                prefs = prefs,
                langCode = currentLangCode,
                strings = strings,
                colors = colors,
                onToggle = { isChecked ->
                    val updated = currentDaySchedule.copy(bookBreakfast = isChecked)
                    scope.launch(Dispatchers.IO) { database.mealDao().insertOrUpdateSchedule(updated) }
                },
                onSelectRestaurant = { selected ->
                    val updated = currentDaySchedule.copy(breakfastRestaurant = selected.ifBlank { null })
                    if (selected.isNotBlank() && prefs.defaultRestaurant.isBlank()) {
                        prefs.defaultRestaurant = selected
                    }
                    scope.launch(Dispatchers.IO) { database.mealDao().insertOrUpdateSchedule(updated) }
                }
            )

            // Lunch
            MealConfigCard(
                dayOfWeek = currentDaySchedule.dayOfWeek,
                mealCode = "lunch",
                mealTitle = ProgresDataFormatter.formatMeal(com.mealbooker.app.actions.MealKind.LUNCH, progresLangMeals),
                emojiIcon = "🍔",
                isEnabled = currentDaySchedule.bookLunch,
                diningHallLabel = strings.diningHall,
                restaurantName = currentDaySchedule.lunchRestaurant?.takeIf { it.isNotBlank() } ?: strings.noRestaurantSet,
                restaurants = cachedRestaurants,
                restaurantDisplayLang = progresLangRestaurants,
                prefs = prefs,
                langCode = currentLangCode,
                strings = strings,
                colors = colors,
                onToggle = { isChecked ->
                    val updated = currentDaySchedule.copy(bookLunch = isChecked)
                    scope.launch(Dispatchers.IO) { database.mealDao().insertOrUpdateSchedule(updated) }
                },
                onSelectRestaurant = { selected ->
                    val updated = currentDaySchedule.copy(lunchRestaurant = selected.ifBlank { null })
                    if (selected.isNotBlank() && prefs.defaultRestaurant.isBlank()) {
                        prefs.defaultRestaurant = selected
                    }
                    scope.launch(Dispatchers.IO) { database.mealDao().insertOrUpdateSchedule(updated) }
                }
            )

            // Dinner
            MealConfigCard(
                dayOfWeek = currentDaySchedule.dayOfWeek,
                mealCode = "dinner",
                mealTitle = ProgresDataFormatter.formatMeal(com.mealbooker.app.actions.MealKind.DINNER, progresLangMeals),
                emojiIcon = "🌙",
                isEnabled = currentDaySchedule.bookDinner,
                diningHallLabel = strings.diningHall,
                restaurantName = currentDaySchedule.dinnerRestaurant?.takeIf { it.isNotBlank() } ?: strings.noRestaurantSet,
                restaurants = cachedRestaurants,
                restaurantDisplayLang = progresLangRestaurants,
                prefs = prefs,
                langCode = currentLangCode,
                strings = strings,
                colors = colors,
                onToggle = { isChecked ->
                    val updated = currentDaySchedule.copy(bookDinner = isChecked)
                    scope.launch(Dispatchers.IO) { database.mealDao().insertOrUpdateSchedule(updated) }
                },
                onSelectRestaurant = { selected ->
                    val updated = currentDaySchedule.copy(dinnerRestaurant = selected.ifBlank { null })
                    if (selected.isNotBlank() && prefs.defaultRestaurant.isBlank()) {
                        prefs.defaultRestaurant = selected
                    }
                    scope.launch(Dispatchers.IO) { database.mealDao().insertOrUpdateSchedule(updated) }
                }
            )
        }

        Spacer(modifier = Modifier.height(20.dp))
    }
}

private fun localizedDayName(dayOfWeek: Int, langCode: String): String = when (langCode) {
    "ar" -> when (dayOfWeek) {
        Calendar.SUNDAY -> "الأحد"
        Calendar.MONDAY -> "الإثنين"
        Calendar.TUESDAY -> "الثلاثاء"
        Calendar.WEDNESDAY -> "الأربعاء"
        Calendar.THURSDAY -> "الخميس"
        Calendar.FRIDAY -> "الجمعة"
        Calendar.SATURDAY -> "السبت"
        else -> ""
    }
    "fr" -> when (dayOfWeek) {
        Calendar.SUNDAY -> "Dimanche"
        Calendar.MONDAY -> "Lundi"
        Calendar.TUESDAY -> "Mardi"
        Calendar.WEDNESDAY -> "Mercredi"
        Calendar.THURSDAY -> "Jeudi"
        Calendar.FRIDAY -> "Vendredi"
        Calendar.SATURDAY -> "Samedi"
        else -> ""
    }
    else -> when (dayOfWeek) {
        Calendar.SUNDAY -> "Sunday"
        Calendar.MONDAY -> "Monday"
        Calendar.TUESDAY -> "Tuesday"
        Calendar.WEDNESDAY -> "Wednesday"
        Calendar.THURSDAY -> "Thursday"
        Calendar.FRIDAY -> "Friday"
        Calendar.SATURDAY -> "Saturday"
        else -> ""
    }
}

@Composable
fun MealConfigCard(
    dayOfWeek: Int,
    mealCode: String,
    mealTitle: String,
    emojiIcon: String = "🍽️",
    isEnabled: Boolean,
    diningHallLabel: String,
    restaurantName: String,
    restaurants: List<String>,
    restaurantDisplayLang: String = "ar",
    prefs: SecurePreferences,
    langCode: String,
    strings: AppStrings,
    colors: ColorScheme,
    onToggle: (Boolean) -> Unit,
    onSelectRestaurant: (String) -> Unit
) {
    val cardBg = if (isEnabled) colors.surface else colors.surface.copy(alpha = 0.5f)
    val cardBorder = if (isEnabled) DarkBorderActive.copy(alpha = 0.35f) else colors.outline
    var dropdownExpanded by remember { mutableStateOf(false) }
    var altDropdownExpanded by remember { mutableStateOf(false) }

    var altConfig by remember(dayOfWeek, mealCode) {
        mutableStateOf(prefs.getAlternatingRestaurant(dayOfWeek, mealCode))
    }
    val isAltActiveThisWeek = remember(altConfig, dayOfWeek) {
        prefs.isAlternateActiveForNextBooking(altConfig, dayOfWeek)
    }

    val dayLabel = localizedDayName(dayOfWeek, langCode)
    val swapLabel = when (langCode) {
        "ar" -> "التبديل الأسبوع القادم مع"
        "fr" -> "Alterner la semaine prochaine avec"
        else -> "Swap next week with"
    }
    val thisWeekLabel = when (langCode) {
        "ar" -> "مطعم يوم $dayLabel القادم"
        "fr" -> "Restaurant pour le prochain $dayLabel"
        else -> "Restaurant for next $dayLabel"
    }
    val nextWeekLabel = when (langCode) {
        "ar" -> "مطعم ما بعد $dayLabel القادم"
        "fr" -> "Restaurant après le prochain $dayLabel"
        else -> "Restaurant after next $dayLabel"
    }
    val dotGreen = EmeraldLight
    val dotRed = Color(0xFFEF4444)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cardBg)
            .border(BorderStroke(1.dp, cardBorder), RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        emojiIcon,
                        fontSize = 16.sp
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        mealTitle,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = colors.onSurface
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                if (isEnabled) Color(0xFF064E3B).copy(alpha = 0.6f) else colors.surfaceVariant
                            )
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            if (isEnabled) strings.active else strings.off,
                            color = if (isEnabled) EmeraldLight else colors.onSurfaceVariant,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Switch(
                    checked = isEnabled,
                    onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = BlueAccent,
                        uncheckedThumbColor = colors.onSurfaceVariant,
                        uncheckedTrackColor = colors.surfaceVariant,
                        uncheckedBorderColor = colors.outline
                    )
                )
            }

            if (isEnabled) {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = colors.outline, thickness = 1.dp)
                Spacer(modifier = Modifier.height(10.dp))

                Column {
                    // Header for Restaurant #1 (shows status dot when alternating is enabled)
                    if (altConfig.enabled) {
                        val primaryIsThisWeek = !isAltActiveThisWeek
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (primaryIsThisWeek) dotGreen else dotRed)
                            )
                            Text(
                                text = if (primaryIsThisWeek) thisWeekLabel else nextWeekLabel,
                                fontSize = 11.sp,
                                color = if (primaryIsThisWeek) dotGreen else dotRed,
                                fontWeight = if (primaryIsThisWeek) FontWeight.SemiBold else FontWeight.Medium
                            )
                        }
                    } else {
                        Text(
                            diningHallLabel,
                            fontSize = 11.sp,
                            color = colors.onSurfaceVariant,
                            fontWeight = FontWeight.Normal
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))

                    val primaryBorderColor = if (altConfig.enabled && !isAltActiveThisWeek) {
                        dotGreen.copy(alpha = 0.65f)
                    } else {
                        colors.outline
                    }

                    Box(modifier = Modifier.fillMaxWidth()) {
                        val primaryDisplayed = if (restaurantName == strings.noRestaurantSet) {
                            restaurantName
                        } else {
                            ProgresDataFormatter.formatRestaurantOrDirectorate(restaurantName, restaurantDisplayLang)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.background)
                                .border(
                                    BorderStroke(
                                        if (altConfig.enabled && !isAltActiveThisWeek) 1.2.dp else 1.dp,
                                        primaryBorderColor
                                    ),
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable { dropdownExpanded = true }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                primaryDisplayed,
                                fontSize = 12.sp,
                                color = colors.onSurface,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = null,
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        if (dropdownExpanded) {
                            RestaurantPickerSheet(
                                title = diningHallLabel,
                                currentSelection = restaurantName,
                                defaultLabel = strings.noRestaurantSet,
                                emptyHint = strings.recordActionsDesc,
                                restaurants = restaurants,
                                displayLang = restaurantDisplayLang,
                                isRtl = strings.isRtl,
                                colors = colors,
                                onSelect = { selected ->
                                    onSelectRestaurant(selected)
                                    if (altConfig.enabled) {
                                        val updated = altConfig.copy(
                                            anchorWeekIndex = prefs.nextBookableWeekIndex(dayOfWeek)
                                        )
                                        altConfig = updated
                                        prefs.setAlternatingRestaurant(dayOfWeek, mealCode, updated)
                                    }
                                    dropdownExpanded = false
                                },
                                onDismiss = { dropdownExpanded = false }
                            )
                        }
                    }

                    // "Swap next week with" compact checkbox row
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                val nextEnabled = !altConfig.enabled
                                val updated = if (nextEnabled) {
                                    altConfig.copy(
                                        enabled = true,
                                        anchorWeekIndex = prefs.nextBookableWeekIndex(dayOfWeek)
                                    )
                                } else {
                                    altConfig.copy(enabled = false)
                                }
                                altConfig = updated
                                prefs.setAlternatingRestaurant(dayOfWeek, mealCode, updated)
                            }
                            .padding(vertical = 4.dp, horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (altConfig.enabled) BlueAccent else Color.Transparent)
                                .border(
                                    BorderStroke(1.5.dp, if (altConfig.enabled) BlueAccent else colors.onSurfaceVariant.copy(alpha = 0.6f)),
                                    RoundedCornerShape(5.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (altConfig.enabled) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                        Text(
                            text = swapLabel,
                            fontSize = 12.sp,
                            fontWeight = if (altConfig.enabled) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (altConfig.enabled) colors.onSurface else colors.onSurfaceVariant
                        )
                    }

                    // Second restaurant selector when alternating is checked
                    if (altConfig.enabled) {
                        Spacer(modifier = Modifier.height(8.dp))
                        val altIsThisWeek = isAltActiveThisWeek
                        val altRawName = altConfig.alternateRestaurant.takeIf { it.isNotBlank() } ?: strings.noRestaurantSet
                        val altDisplayName = if (altRawName == strings.noRestaurantSet) {
                            altRawName
                        } else {
                            ProgresDataFormatter.formatRestaurantOrDirectorate(altRawName, restaurantDisplayLang)
                        }
                        val altBorderColor = if (altIsThisWeek) dotGreen.copy(alpha = 0.65f) else colors.outline

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (altIsThisWeek) dotGreen else dotRed)
                            )
                            Text(
                                text = if (altIsThisWeek) thisWeekLabel else nextWeekLabel,
                                fontSize = 11.sp,
                                color = if (altIsThisWeek) dotGreen else dotRed,
                                fontWeight = if (altIsThisWeek) FontWeight.SemiBold else FontWeight.Medium
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))

                        Box(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colors.background)
                                    .border(
                                        BorderStroke(if (altIsThisWeek) 1.2.dp else 1.dp, altBorderColor),
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable { altDropdownExpanded = true }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    altDisplayName,
                                    fontSize = 12.sp,
                                    color = if (altConfig.alternateRestaurant.isNotBlank()) colors.onSurface else colors.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Default.ArrowDropDown,
                                    contentDescription = null,
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            if (altDropdownExpanded) {
                                RestaurantPickerSheet(
                                    title = swapLabel,
                                    currentSelection = altRawName,
                                    defaultLabel = strings.noRestaurantSet,
                                    emptyHint = strings.recordActionsDesc,
                                    restaurants = restaurants,
                                    displayLang = restaurantDisplayLang,
                                    isRtl = strings.isRtl,
                                    colors = colors,
                                    onSelect = { selected ->
                                        val updated = altConfig.copy(
                                            alternateRestaurant = selected.trim(),
                                            anchorWeekIndex = prefs.nextBookableWeekIndex(dayOfWeek)
                                        )
                                        altConfig = updated
                                        prefs.setAlternatingRestaurant(dayOfWeek, mealCode, updated)
                                        altDropdownExpanded = false
                                    },
                                    onDismiss = { altDropdownExpanded = false }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestaurantPickerSheet(
    title: String,
    currentSelection: String,
    defaultLabel: String,
    emptyHint: String,
    restaurants: List<String>,
    displayLang: String = "ar",
    isRtl: Boolean,
    colors: ColorScheme,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val pickerContext = LocalContext.current
    val pickerPrefs = remember(pickerContext) { SecurePreferences(pickerContext) }
    val rankedRestaurants = remember(restaurants) { pickerPrefs.sortRestaurantsByUsage(restaurants) }
    var searchQuery by remember { mutableStateOf("") }
    val filtered = remember(rankedRestaurants, searchQuery, displayLang) {
        if (searchQuery.isBlank()) rankedRestaurants
        else {
            val q = searchQuery.trim()
            rankedRestaurants.filter { raw ->
                raw.contains(q, ignoreCase = true) ||
                    ProgresDataFormatter.formatRestaurantOrDirectorate(raw, displayLang).contains(q, ignoreCase = true)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.onSurface,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title.trimEnd(':'),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = colors.onSurface
            )

            if (restaurants.size > 5) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    placeholder = {
                        val searchHint = when {
                            isRtl -> "ابحث عن مطعم..."
                            LocalContext.current.let { SecurePreferences(it).appLanguage } == "fr" -> "Rechercher un restaurant..."
                            else -> "Search dining hall..."
                        }
                        Text(
                            searchHint,
                            fontSize = 13.sp,
                            color = colors.onSurfaceVariant
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = null,
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BlueAccent,
                        unfocusedBorderColor = colors.outline,
                        focusedContainerColor = colors.background,
                        unfocusedContainerColor = colors.background
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (restaurants.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.background)
                        .padding(16.dp)
                ) {
                    Text(
                        emptyHint,
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (searchQuery.isBlank()) {
                        item(key = "default_option") {
                            val isDefault = currentSelection == defaultLabel
                            RestaurantOptionRow(
                                label = defaultLabel,
                                isSelected = isDefault,
                                isMuted = true,
                                colors = colors,
                                onClick = { onSelect("") }
                            )
                        }
                    }

                    items(filtered, key = { it }) { item ->
                        RestaurantOptionRow(
                            label = ProgresDataFormatter.formatRestaurantOrDirectorate(item, displayLang),
                            isSelected = item == currentSelection,
                            isMuted = false,
                            colors = colors,
                            onClick = {
                                pickerPrefs.recordRestaurantUsed(item)
                                onSelect(item)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RestaurantOptionRow(
    label: String,
    isSelected: Boolean,
    isMuted: Boolean,
    colors: ColorScheme,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) BlueSubtle else colors.background)
            .border(
                BorderStroke(1.dp, if (isSelected) BlueAccent.copy(alpha = 0.6f) else colors.outline),
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = when {
                isSelected -> BlueLight
                isMuted -> colors.onSurfaceVariant
                else -> colors.onSurface
            },
            modifier = Modifier.weight(1f)
        )
        if (isSelected) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                tint = BlueLight,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

fun isAccessibilityServiceEnabled(context: Context): Boolean {
    val expectedServiceName = "${context.packageName}/${com.mealbooker.app.service.ProgresAccessibilityService::class.java.name}"
    val enabledServices = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    return enabledServices.contains(expectedServiceName)
}
