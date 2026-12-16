package com.mealbooker.app.ui.screens

import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.mealbooker.app.AppLanguage
import com.mealbooker.app.AppStrings
import com.mealbooker.app.AppThemeMode
import com.mealbooker.app.Localization
import com.mealbooker.app.data.pref.ProgresDataFormatter
import com.mealbooker.app.data.pref.SecurePreferences
import com.mealbooker.app.service.BookingScheduler
import com.mealbooker.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SettingsPage {
    Menu, Appearance, ExtractedData, Credentials, Notifications, Scheduler, AppAccess, Feedback, Support, About
}

private enum class SchedulerTimeTarget {
    AutoBook, Alarm, Reminder
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(
    currentPage: SettingsPage,
    onPageChange: (SettingsPage) -> Unit,
    onBackFromSubPage: () -> Unit,
    onLanguageChanged: (String) -> Unit,
    onThemeChanged: (String) -> Unit,
    initialFeedbackTicketId: String? = null
) {
    val context = LocalContext.current
    val prefs = remember { SecurePreferences(context) }
    val colors = MaterialTheme.colorScheme

    var currentLangCode by remember { mutableStateOf(prefs.appLanguage) }
    var currentThemeCode by remember { mutableStateOf(prefs.appTheme) }

    val strings: AppStrings = remember(currentLangCode) {
        Localization.getStrings(currentLangCode)
    }

    var studentId by remember { mutableStateOf("") }
    var savedStudentId by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var hasSavedPassword by remember { mutableStateOf(false) }

    fun openCredentialsWithAuth() {
        if (!prefs.hasSavedPassword || prefs.isCredentialsAuthValid()) {
            onPageChange(SettingsPage.Credentials)
            return
        }
        val activity = context.findFragmentActivity() ?: return
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val biometricManager = BiometricManager.from(context)
        when (biometricManager.canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> {
                // No screen lock or biometric enrolled on device
                prefs.lastCredsAuthTimestamp = System.currentTimeMillis()
                onPageChange(SettingsPage.Credentials)
                return
            }
            BiometricManager.BIOMETRIC_SUCCESS -> Unit
            else -> return
        }

        val executor = ContextCompat.getMainExecutor(context)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    prefs.lastCredsAuthTimestamp = System.currentTimeMillis()
                    onPageChange(SettingsPage.Credentials)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_CANCELED
                    ) {
                        Toast.makeText(context, errString, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )

        val promptTitle = when (currentLangCode) {
            "ar" -> "تأكيد الهوية"
            "fr" -> "Vérification requise"
            else -> "Verify Identity"
        }
        val promptSub = when (currentLangCode) {
            "ar" -> "استخدم البصمة أو رمز القفل لفتح بيانات الدخول"
            "fr" -> "Utilisez votre empreinte ou code PIN pour accéder aux identifiants"
            else -> "Use fingerprint or device PIN to open login info"
        }
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(promptTitle)
            .setSubtitle(promptSub)
            .setAllowedAuthenticators(authenticators)
            .build()
        prompt.authenticate(promptInfo)
    }

    // Never load or display the saved password in UI state — field is always empty to replace only
    LaunchedEffect(currentPage) {
        if (currentPage == SettingsPage.Credentials) {
            password = ""
            passwordVisible = false
            val (savedId, savedHasPass) = withContext(Dispatchers.IO) {
                prefs.studentId to prefs.hasSavedPassword
            }
            if (savedHasPass && !prefs.isCredentialsAuthValid()) {
                onPageChange(SettingsPage.Menu)
                openCredentialsWithAuth()
            } else {
                studentId = savedId
                savedStudentId = savedId.trim()
                hasSavedPassword = savedHasPass
            }
        } else {
            password = ""
            passwordVisible = false
        }
    }

    var isAutoEnabled by remember { mutableStateOf(prefs.isAutomationEnabled) }
    var terminateAssistant by remember { mutableStateOf(prefs.terminateAutoAssistant) }
    var autoEnterCreds by remember { mutableStateOf(prefs.autoLoginOnlyEnabled) }
    var selectedSchedDayIndex by remember {
        mutableIntStateOf((java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) - 1).coerceIn(0, 6))
    }
    var dayConfigs by remember {
        mutableStateOf((1..7).map { prefs.getDaySchedulerConfig(it) })
    }
    var timePickerTarget by remember { mutableStateOf<SchedulerTimeTarget?>(null) }

    fun enforceSafeZones(cfg: SecurePreferences.DaySchedulerConfig): SecurePreferences.DaySchedulerConfig {
        val cutoffMin = 23 * 60 + 55 // 23:55 (safe zone before 12:00 AM)
        val startMin = cfg.startHour * 60 + cfg.startMinute
        val remaining = (cutoffMin - startMin).coerceAtLeast(0)
        var newRetryCount = cfg.retryCount
        var newRetryGap = cfg.retryGapMinutes
        if (newRetryCount > 0) {
            val maxSafeGap = remaining / newRetryCount
            if (maxSafeGap < 5) {
                newRetryCount = 0
            } else if (newRetryGap > maxSafeGap) {
                newRetryGap = maxSafeGap
            }
        }

        val remStartMin = cfg.reminderHour * 60 + cfg.reminderMinute
        val remRemaining = (cutoffMin - remStartMin).coerceAtLeast(0)
        var newRemCount = cfg.reminderRepeatCount
        var newRemGap = cfg.reminderIntervalMinutes
        if (newRemCount > 0) {
            val maxRemGap = remRemaining / newRemCount
            if (maxRemGap < 5) {
                newRemCount = 0
            } else if (newRemGap > maxRemGap) {
                newRemGap = maxRemGap
            }
        }

        val alarmStartMin = cfg.alarmHour * 60 + cfg.alarmMinute
        val alarmRemaining = (cutoffMin - alarmStartMin).coerceAtLeast(5)
        val newAlarmSnooze = cfg.alarmSnoozeMinutes.coerceIn(5, alarmRemaining)

        return cfg.copy(
            retryCount = newRetryCount,
            retryGapMinutes = newRetryGap.coerceAtLeast(5),
            alarmSnoozeMinutes = newAlarmSnooze,
            reminderRepeatCount = newRemCount,
            reminderIntervalMinutes = newRemGap.coerceAtLeast(5)
        )
    }

    fun samePresetValues(a: SecurePreferences.DaySchedulerConfig, b: SecurePreferences.DaySchedulerConfig): Boolean =
        a.startHour == b.startHour &&
            a.startMinute == b.startMinute &&
            a.retryCount == b.retryCount &&
            a.retryGapMinutes == b.retryGapMinutes &&
            a.alarmEnabled == b.alarmEnabled &&
            a.alarmHour == b.alarmHour &&
            a.alarmMinute == b.alarmMinute &&
            a.alarmSnoozeMinutes == b.alarmSnoozeMinutes &&
            a.reminderEnabled == b.reminderEnabled &&
            a.reminderHour == b.reminderHour &&
            a.reminderMinute == b.reminderMinute &&
            a.reminderRepeatCount == b.reminderRepeatCount &&
            a.reminderIntervalMinutes == b.reminderIntervalMinutes

    var presetSources by remember {
        mutableStateOf((1..7).associateWith { prefs.getDayPresetSource(it) })
    }
    var customPresets by remember {
        mutableStateOf(
            (1..7).associateWith { dow ->
                val saved = prefs.getDayCustomPreset(dow)
                if (saved != null) {
                    saved
                } else {
                    // Seed from existing already-customized day config so nothing is lost on upgrade
                    val cur = dayConfigs.firstOrNull { it.dayOfWeek == dow }
                    val def = SecurePreferences.DaySchedulerConfig(dayOfWeek = dow, enabled = true)
                    if (cur != null && !samePresetValues(cur, def) && !prefs.getDayPresetSource(dow).startsWith("day_")) {
                        prefs.saveDayCustomPreset(cur)
                        cur.copy(enabled = true)
                    } else null
                }
            }
        )
    }

    fun updateDayConfig(updated: SecurePreferences.DaySchedulerConfig, explicitPresetSource: String? = null) {
        val safe = enforceSafeZones(updated)
        val prev = dayConfigs.firstOrNull { it.dayOfWeek == safe.dayOfWeek }
        val defaultTemplate = SecurePreferences.DaySchedulerConfig(dayOfWeek = safe.dayOfWeek, enabled = true)
        val valuesEditedByUser = explicitPresetSource == null && (prev == null || !samePresetValues(prev, safe))
        val newSource = when {
            explicitPresetSource != null -> explicitPresetSource
            !valuesEditedByUser -> presetSources[safe.dayOfWeek] ?: "default"
            samePresetValues(safe, defaultTemplate) -> "default"
            else -> "custom"
        }
        // Any user edit saves into THIS day's own custom preset (never mutates Default or another day's preset!)
        if (valuesEditedByUser && newSource == "custom") {
            prefs.saveDayCustomPreset(safe)
            customPresets = customPresets + (safe.dayOfWeek to safe.copy(enabled = true))
        }
        prefs.setDaySchedulerConfig(safe)
        prefs.setDayPresetSource(safe.dayOfWeek, newSource)
        presetSources = presetSources + (safe.dayOfWeek to newSource)
        dayConfigs = dayConfigs.map { if (it.dayOfWeek == safe.dayOfWeek) safe else it }
        BookingScheduler.scheduleDailyBooking(context)
    }

    var langMenuExpanded by remember { mutableStateOf(false) }
    var themeMenuExpanded by remember { mutableStateOf(false) }

    // Live system permissions state refreshed on ON_RESUME
    val powerManager = remember { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    val notificationManager = remember { context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager }
    var isBatteryWhitelisted by remember { mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName)) }
    var isDndGranted by remember {
        mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.M || notificationManager.isNotificationPolicyAccessGranted)
    }
    var isAccessibilityOn by remember { mutableStateOf(isAccessibilityServiceEnabled(context)) }
    var isOverlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }

    DisposableEffect(context) {
        val lifecycle = (context as? LifecycleOwner)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isBatteryWhitelisted = powerManager.isIgnoringBatteryOptimizations(context.packageName)
                isDndGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || notificationManager.isNotificationPolicyAccessGranted
                isAccessibilityOn = isAccessibilityServiceEnabled(context)
                isOverlayGranted = Settings.canDrawOverlays(context)
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    BackHandler(enabled = currentPage != SettingsPage.Menu) {
        if (currentPage == SettingsPage.ExtractedData) {
            onPageChange(SettingsPage.Appearance)
        } else {
            onBackFromSubPage()
        }
    }

    // Localized titles for the 6 pages (strict single-language purity)
    val labelAppearance = when (currentLangCode) {
        "ar" -> "اللغة والمظهر"
        "fr" -> "Langue et Thèmes"
        else -> "Language & Themes"
    }
    val subAppearance = when (currentLangCode) {
        "ar" -> "تغيير لغة التطبيق والوضع الداكن/الفاتح"
        "fr" -> "Langue de l'application et thème"
        else -> "App language and Dark / Light theme"
    }
    val labelExtractedData = when (currentLangCode) {
        "ar" -> "البيانات المستخرجة من بروقرس"
        "fr" -> "Données extraites de PROGRES"
        else -> "Extracted Data from PROGRES"
    }
    val subExtractedData = when (currentLangCode) {
        "ar" -> "لغة عرض أسماء المطاعم والوجبات والأيام"
        "fr" -> "Langue d'affichage des restaurants, repas et jours"
        else -> "Display language for restaurants, meals & days"
    }
    val labelCreds = when (currentLangCode) {
        "ar" -> "بيانات الدخول"
        "fr" -> "Identifiants PROGRES"
        else -> "Login Info"
    }
    val subCreds = when (currentLangCode) {
        "ar" -> "رقم التسجيل وكلمة المرور المشفرة محلياً"
        "fr" -> "Numéro d'inscription et mot de passe chiffrés"
        else -> "Locally encrypted registration ID & password"
    }
    val labelNotifs = when (currentLangCode) {
        "ar" -> "الإشعارات"
        "fr" -> "Notifications"
        else -> "Notifications"
    }
    val subNotifs = when (currentLangCode) {
        "ar" -> "تنبيهات الحجز، التذكيرات، والصوت"
        "fr" -> "Alertes de réservation, rappels et son"
        else -> "Booking alerts, reminders & sound"
    }
    val labelScheduler = when (currentLangCode) {
        "ar" -> "المُجدول التلقائي"
        "fr" -> "Planificateur"
        else -> "Scheduler"
    }
    val subScheduler = when (currentLangCode) {
        "ar" -> "وقت التشغيل اليومي ومساعد تسجيل الدخول"
        "fr" -> "Heure quotidienne et assistant de connexion"
        else -> "Daily run time & assistant behavior"
    }
    val labelAccess = when (currentLangCode) {
        "ar" -> "صلاحيات التطبيق"
        "fr" -> "Accès de l'application"
        else -> "App Access"
    }
    val subAccess = when (currentLangCode) {
        "ar" -> "البطارية، عدم الإزعاج، إمكانية الوصول، والنافذة العائمة"
        "fr" -> "Batterie, Ne pas déranger, Accessibilité"
        else -> "Battery, Do Not Disturb, Accessibility & Overlay"
    }
    val labelAbout = when (currentLangCode) {
        "ar" -> "حول التطبيق"
        "fr" -> "À propos"
        else -> "About"
    }
    val subAbout = when (currentLangCode) {
        "ar" -> "الإصدار، الخصوصية، والعمل دون إنترنت"
        "fr" -> "Version, confidentialité et mode hors ligne"
        else -> "Version, offline privacy & details"
    }
    val labelFeedback = when (currentLangCode) {
        "ar" -> "الدعم والملاحظات"
        "fr" -> "Support & Avis"
        else -> "Feedback & Tickets"
    }
    val subFeedback = when (currentLangCode) {
        "ar" -> "أرسل بلاغاً، اقتراحاً، أو تواصل عبر التذاكر"
        "fr" -> "Signaler un bug, proposer une idée ou discuter"
        else -> "Report bugs, request features & chat with support"
    }

    var feedbackInitialCategory by remember { mutableStateOf<com.mealbooker.app.data.feedback.TicketCategory?>(null) }
    val menuScrollState = rememberScrollState()

    if (currentPage == SettingsPage.Notifications) {
        NotificationsScreen(onBack = onBackFromSubPage)
        return
    }
    if (currentPage == SettingsPage.Feedback) {
        FeedbackScreen(
            onBack = {
                feedbackInitialCategory = null
                onBackFromSubPage()
            },
            initialTicketId = initialFeedbackTicketId,
            initialCategory = feedbackInitialCategory
        )
        return
    }
    if (currentPage == SettingsPage.Support) {
        SupportScreen(
            langCode = currentLangCode,
            onBack = onBackFromSubPage,
            onOpenReview = {
                feedbackInitialCategory = com.mealbooker.app.data.feedback.TicketCategory.REVIEW
                onPageChange(SettingsPage.Feedback)
            }
        )
        return
    }

    val subPageScrollState = remember(currentPage) { ScrollState(0) }
    val activeScrollState = if (currentPage == SettingsPage.Menu) menuScrollState else subPageScrollState

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(activeScrollState)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when (currentPage) {
            SettingsPage.Menu -> {
                Text(
                    strings.settings,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = colors.onBackground,
                    modifier = Modifier.padding(bottom = 4.dp)
                )

                SettingsMenuRow(
                    icon = Icons.Default.Palette,
                    iconTint = BlueLight,
                    title = labelAppearance,
                    subtitle = subAppearance,
                    colors = colors,
                    onClick = { onPageChange(SettingsPage.Appearance) }
                )
                SettingsMenuRow(
                    icon = Icons.Default.Lock,
                    iconTint = BlueLight,
                    title = labelCreds,
                    subtitle = subCreds,
                    colors = colors,
                    onClick = { openCredentialsWithAuth() }
                )
                SettingsMenuRow(
                    icon = Icons.Default.Notifications,
                    iconTint = OrangeMeal,
                    title = labelNotifs,
                    subtitle = subNotifs,
                    colors = colors,
                    onClick = { onPageChange(SettingsPage.Notifications) }
                )
                SettingsMenuRow(
                    icon = Icons.Default.Schedule,
                    iconTint = OrangeMeal,
                    title = labelScheduler,
                    subtitle = subScheduler,
                    colors = colors,
                    onClick = { onPageChange(SettingsPage.Scheduler) }
                )
                com.mealbooker.app.ui.components.TakeABreakCard(
                    prefs = prefs,
                    langCode = currentLangCode,
                    colors = colors
                )
                SettingsMenuRow(
                    icon = Icons.Default.AdminPanelSettings,
                    iconTint = BlueLight,
                    title = labelAccess,
                    subtitle = subAccess,
                    colors = colors,
                    onClick = { onPageChange(SettingsPage.AppAccess) }
                )

                // Compact Screen Calibration card (Edit + Test icons in one neat row)
                val calibrationStore = remember { com.mealbooker.app.service.CalibrationStore(context) }
                val isCalibratedInSettings = calibrationStore.isCalibrated
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surface)
                        .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (isCalibratedInSettings) Icons.Default.CheckCircle else Icons.Default.Adjust,
                                contentDescription = null,
                                tint = if (isCalibratedInSettings) EmeraldLight else BlueLight,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = when (currentLangCode) {
                                        "ar" -> "معايرة الشاشة"
                                        "fr" -> "Calibration de l'écran"
                                        else -> "Screen Calibration"
                                    },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = colors.onSurface
                                )
                                Text(
                                    text = if (isCalibratedInSettings) {
                                        when (currentLangCode) {
                                            "ar" -> "مضبوطة ✓ — تعديل أو اختبار"
                                            "fr" -> "Prête ✓ — modifier ou tester"
                                            else -> "Ready ✓ — edit or test steps"
                                        }
                                    } else {
                                        when (currentLangCode) {
                                            "ar" -> "غير مضبوطة بعد"
                                            "fr" -> "Non calibrée"
                                            else -> "Not calibrated yet"
                                        }
                                    },
                                    fontSize = 11.5.sp,
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Edit Calibration Icon Button
                            Surface(
                                onClick = {
                                    if (prefs.studentId.isBlank() || prefs.password.isBlank()) {
                                        Toast.makeText(context, strings.missingCredentialsAlert, Toast.LENGTH_LONG).show()
                                        openCredentialsWithAuth()
                                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                                        Toast.makeText(context, strings.permissionOverlayRequired, Toast.LENGTH_LONG).show()
                                        context.startActivity(
                                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                        )
                                    } else {
                                        context.startService(Intent(context, com.mealbooker.app.service.CalibrationOverlayService::class.java))
                                        Toast.makeText(context, strings.recorderStartedToast, Toast.LENGTH_LONG).show()
                                        BookingScheduler.launchProgres(context)
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = BlueAccent.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, BlueAccent.copy(alpha = 0.45f)),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = strings.editCalibrationBtn,
                                        tint = BlueLight,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }

                            // Test Steps (Dry Run) Icon Button
                            Surface(
                                onClick = {
                                    if (!isAccessibilityOn) {
                                        Toast.makeText(context, strings.serviceTapToEnable, Toast.LENGTH_LONG).show()
                                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                    } else if (prefs.studentId.isBlank() || prefs.password.isBlank()) {
                                        Toast.makeText(context, strings.missingCredentialsAlert, Toast.LENGTH_LONG).show()
                                        openCredentialsWithAuth()
                                    } else {
                                        Toast.makeText(context, strings.testCalibrationStartedToast, Toast.LENGTH_LONG).show()
                                        BookingScheduler.triggerDryRunTest(context)
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = EmeraldLight.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, EmeraldLight.copy(alpha = 0.45f)),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Science,
                                        contentDescription = strings.testCalibrationBtn,
                                        tint = EmeraldLight,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                SettingsMenuRow(
                    icon = Icons.Default.SupportAgent,
                    iconTint = EmeraldLight,
                    title = labelFeedback,
                    subtitle = subFeedback,
                    colors = colors,
                    onClick = {
                        feedbackInitialCategory = null
                        onPageChange(SettingsPage.Feedback)
                    }
                )
                SettingsMenuRow(
                    icon = Icons.Default.Favorite,
                    iconTint = Color(0xFFFF5E5B),
                    title = when (currentLangCode) {
                        "ar" -> "ادعم Mello"
                        "fr" -> "Soutenir Mello"
                        else -> "Support Mello"
                    },
                    subtitle = when (currentLangCode) {
                        "ar" -> "رسالة من Kurei، Ko-fi، صفحة المشروع والتقييمات"
                        "fr" -> "Un mot de Kurei, Ko-fi, page du projet & avis"
                        else -> "A note from Kurei, Ko-fi, project page & reviews"
                    },
                    colors = colors,
                    onClick = { onPageChange(SettingsPage.Support) }
                )
                SettingsMenuRow(
                    icon = Icons.Default.Info,
                    iconTint = colors.onSurfaceVariant,
                    title = labelAbout,
                    subtitle = subAbout,
                    colors = colors,
                    onClick = { onPageChange(SettingsPage.About) }
                )
            }

            SettingsPage.Appearance -> {
                SettingsSubPageHeader(
                    title = labelAppearance,
                    onBack = onBackFromSubPage,
                    colors = colors
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surface)
                        .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        // Language Dropdown
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Language, contentDescription = null, tint = BlueLight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(strings.languageTitle, fontWeight = FontWeight.Bold, color = colors.onSurface, fontSize = 14.sp)
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(strings.languageDesc, fontSize = 11.sp, color = colors.onSurfaceVariant)
                            Spacer(modifier = Modifier.height(8.dp))

                            val activeLang = AppLanguage.values().firstOrNull { it.code == currentLangCode } ?: AppLanguage.SYSTEM
                            Box {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(colors.background)
                                        .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(8.dp))
                                        .clickable { langMenuExpanded = true }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(activeLang.displayName, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = colors.onSurfaceVariant)
                                }

                                DropdownMenu(
                                    expanded = langMenuExpanded,
                                    onDismissRequest = { langMenuExpanded = false },
                                    modifier = Modifier.background(colors.surface)
                                ) {
                                    AppLanguage.values().forEach { lang ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    lang.displayName,
                                                    fontWeight = if (lang.code == currentLangCode) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (lang.code == currentLangCode) BlueLight else colors.onSurface
                                                )
                                            },
                                            onClick = {
                                                currentLangCode = lang.code
                                                prefs.appLanguage = lang.code
                                                onLanguageChanged(lang.code)
                                                langMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = colors.outline, thickness = 1.dp)

                        // Theme Dropdown
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Palette, contentDescription = null, tint = BlueLight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(strings.themeTitle, fontWeight = FontWeight.Bold, color = colors.onSurface, fontSize = 14.sp)
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(strings.themeDesc, fontSize = 11.sp, color = colors.onSurfaceVariant)
                            Spacer(modifier = Modifier.height(8.dp))

                            val activeTheme = AppThemeMode.values().firstOrNull { it.code == currentThemeCode } ?: AppThemeMode.SYSTEM
                            val themeDisplayName = when (currentLangCode) {
                                "ar" -> activeTheme.displayNameAr
                                "fr" -> activeTheme.displayNameFr
                                else -> activeTheme.displayNameEn
                            }

                            Box {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(colors.background)
                                        .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(8.dp))
                                        .clickable { themeMenuExpanded = true }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(themeDisplayName, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = colors.onSurfaceVariant)
                                }

                                DropdownMenu(
                                    expanded = themeMenuExpanded,
                                    onDismissRequest = { themeMenuExpanded = false },
                                    modifier = Modifier.background(colors.surface)
                                ) {
                                    AppThemeMode.values().forEach { themeMode ->
                                        val label = when (currentLangCode) {
                                            "ar" -> themeMode.displayNameAr
                                            "fr" -> themeMode.displayNameFr
                                            else -> themeMode.displayNameEn
                                        }
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    label,
                                                    fontWeight = if (themeMode.code == currentThemeCode) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (themeMode.code == currentThemeCode) BlueLight else colors.onSurface
                                                )
                                            },
                                            onClick = {
                                                currentThemeCode = themeMode.code
                                                prefs.appTheme = themeMode.code
                                                onThemeChanged(themeMode.code)
                                                themeMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Extracted Data from PROGRES row (placed right under Theme, above Ticket Colors)
                SettingsMenuRow(
                    icon = Icons.Default.Translate,
                    iconTint = EmeraldLight,
                    title = labelExtractedData,
                    subtitle = subExtractedData,
                    colors = colors,
                    onClick = { onPageChange(SettingsPage.ExtractedData) }
                )

                // Ticket Colors Card
                var breakfastColorId by remember { mutableStateOf(prefs.breakfastColorId) }
                var lunchColorId by remember { mutableStateOf(prefs.lunchColorId) }
                var dinnerColorId by remember { mutableStateOf(prefs.dinnerColorId) }

                val ticketColorsTitle = when (currentLangCode) {
                    "ar" -> "ألوان التذاكر"
                    "fr" -> "Couleurs des tickets"
                    else -> "Ticket Colors"
                }
                val ticketColorsDesc = when (currentLangCode) {
                    "ar" -> "اختر لون كل وجبة في صفحة حجوزاتي"
                    "fr" -> "Choisissez la couleur de chaque repas"
                    else -> "Customize the gradient color for each meal ticket"
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surface)
                        .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.ConfirmationNumber, contentDescription = null, tint = BlueLight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(ticketColorsTitle, fontWeight = FontWeight.Bold, color = colors.onSurface, fontSize = 14.sp)
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(ticketColorsDesc, fontSize = 11.sp, color = colors.onSurfaceVariant)
                        }

                        MealColorPickerRow(
                            label = "☕ ${strings.breakfast}",
                            selectedId = breakfastColorId,
                            colors = colors,
                            onSelect = { id ->
                                breakfastColorId = id
                                prefs.breakfastColorId = id
                                TicketColorPresets.version++
                            }
                        )
                        HorizontalDivider(color = colors.outline, thickness = 1.dp)
                        MealColorPickerRow(
                            label = "🍔 ${strings.lunch}",
                            selectedId = lunchColorId,
                            colors = colors,
                            onSelect = { id ->
                                lunchColorId = id
                                prefs.lunchColorId = id
                                TicketColorPresets.version++
                            }
                        )
                        HorizontalDivider(color = colors.outline, thickness = 1.dp)
                        MealColorPickerRow(
                            label = "🌙 ${strings.dinner}",
                            selectedId = dinnerColorId,
                            colors = colors,
                            onSelect = { id ->
                                dinnerColorId = id
                                prefs.dinnerColorId = id
                                TicketColorPresets.version++
                            }
                        )
                    }
                }
            }

            SettingsPage.Credentials -> {
                SettingsSubPageHeader(
                    title = labelCreds,
                    onBack = onBackFromSubPage,
                    colors = colors
                )

                val privacyGreen = Color(0xFF10B981)
                val privacyNoteTitle = when (currentLangCode) {
                    "ar" -> "محفوظة على جهازك فقط"
                    "fr" -> "Stocké uniquement sur votre appareil"
                    else -> "Stored on your device only"
                }
                val privacyNoteDesc = when (currentLangCode) {
                    "ar" -> "بيانات الدخول هذه تبقى مشفّرة داخل جهازك ولا تغادره أو تُرسل إلى أي خادم أبداً."
                    "fr" -> "Ces informations restent chiffrées sur votre appareil et ne le quittent jamais."
                    else -> "This info stays encrypted on your device and never leaves it."
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(privacyGreen.copy(alpha = 0.10f))
                        .border(BorderStroke(1.dp, privacyGreen.copy(alpha = 0.35f)), RoundedCornerShape(14.dp))
                        .padding(horizontal = 13.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = privacyGreen,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = privacyNoteTitle,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface,
                            fontSize = 12.5.sp
                        )
                        Text(
                            text = privacyNoteDesc,
                            color = colors.onSurfaceVariant,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surface)
                        .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(strings.credentialsTitle, fontWeight = FontWeight.Bold, color = colors.onSurface, fontSize = 14.sp)

                        OutlinedTextField(
                            value = studentId,
                            onValueChange = { studentId = it },
                            label = { Text(strings.studentIdLabel, color = colors.onSurfaceVariant) },
                            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, tint = BlueLight) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = BlueAccent,
                                unfocusedBorderColor = colors.outline,
                                focusedTextColor = colors.onSurface,
                                unfocusedTextColor = colors.onSurface
                            )
                        )

                        val trimmedId = studentId.trim()
                        val studentIdChanged = hasSavedPassword && trimmedId != savedStudentId

                        val pwdLabel = if (hasSavedPassword && !studentIdChanged) {
                            when (currentLangCode) {
                                "ar" -> "كلمة مرور جديدة (اختياري)"
                                "fr" -> "Nouveau mot de passe (facultatif)"
                                else -> "New Password (optional)"
                            }
                        } else {
                            strings.passwordLabel
                        }
                        val pwdPlaceholder = when {
                            studentIdChanged -> when (currentLangCode) {
                                "ar" -> "أدخل كلمة المرور لرقم التسجيل الجديد"
                                "fr" -> "Saisissez le mot de passe du nouvel identifiant"
                                else -> "Enter password for the new student ID"
                            }
                            hasSavedPassword -> when (currentLangCode) {
                                "ar" -> "اتركها فارغة للإبقاء على المحفوظة"
                                "fr" -> "Laisser vide pour garder l'actuel"
                                else -> "Leave empty to keep saved password"
                            }
                            else -> null
                        }
                        val pwdSupporting = when {
                            studentIdChanged && password.isEmpty() -> when (currentLangCode) {
                                "ar" -> "تم تغيير رقم التسجيل — أدخل كلمة المرور الخاصة بهذا الحساب الجديد."
                                "fr" -> "Numéro d'inscription modifié — saisissez le mot de passe de ce nouveau compte."
                                else -> "Student ID changed — enter the password for this new account."
                            }
                            hasSavedPassword && password.isEmpty() -> when (currentLangCode) {
                                "ar" -> "كلمة المرور محفوظة (مخفية لحمايتك). أدخل كلمة جديدة فقط لاستبدالها."
                                "fr" -> "Un mot de passe est enregistré (masqué par sécurité). Saisissez-en un nouveau uniquement pour le remplacer."
                                else -> "A password is saved (hidden for your security). Enter a new one only to replace it."
                            }
                            else -> null
                        }

                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(pwdLabel, color = colors.onSurfaceVariant) },
                            placeholder = pwdPlaceholder?.let { hint ->
                                { Text(hint, color = colors.onSurfaceVariant.copy(alpha = 0.65f), fontSize = 13.sp) }
                            },
                            supportingText = pwdSupporting?.let { note ->
                                {
                                    Text(
                                        note,
                                        color = if (studentIdChanged && password.isEmpty()) RedError else colors.onSurfaceVariant,
                                        fontSize = 11.5.sp,
                                        lineHeight = 15.sp
                                    )
                                }
                            },
                            isError = studentIdChanged && password.isEmpty(),
                            leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, tint = BlueLight) },
                            trailingIcon = {
                                if (password.isNotEmpty()) {
                                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                        Icon(
                                            imageVector = if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                            contentDescription = null,
                                            tint = colors.onSurfaceVariant
                                        )
                                    }
                                }
                            },
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = BlueAccent,
                                unfocusedBorderColor = colors.outline,
                                focusedTextColor = colors.onSurface,
                                unfocusedTextColor = colors.onSurface
                            )
                        )

                        Button(
                            onClick = {
                                val currentTrimmedId = studentId.trim()
                                val idChangedNow = hasSavedPassword && currentTrimmedId != savedStudentId
                                if (idChangedNow && password.isEmpty()) {
                                    val requirePwdMsg = when (currentLangCode) {
                                        "ar" -> "تم تغيير رقم التسجيل — يرجى إدخال كلمة المرور للحساب الجديد"
                                        "fr" -> "Numéro d'inscription modifié — veuillez saisir le mot de passe du nouveau compte"
                                        else -> "Student ID changed — please enter the password for the new account"
                                    }
                                    Toast.makeText(context, requirePwdMsg, Toast.LENGTH_LONG).show()
                                    return@Button
                                }
                                val saved = if (password.isNotEmpty()) {
                                    prefs.saveCredentials(currentTrimmedId, password).also { ok ->
                                        if (ok) {
                                            savedStudentId = currentTrimmedId
                                            hasSavedPassword = true
                                            password = ""
                                            passwordVisible = false
                                        }
                                    }
                                } else {
                                    prefs.saveStudentId(currentTrimmedId).also { ok ->
                                        if (ok) {
                                            savedStudentId = currentTrimmedId
                                        }
                                    }
                                }
                                if (saved) {
                                    prefs.lastCredsAuthTimestamp = System.currentTimeMillis()
                                }
                                val toastMsg = if (saved) {
                                    strings.credentialsSaved
                                } else {
                                    when (currentLangCode) {
                                        "ar" -> "تعذر التشفير الآمن على هذا الجهاز — لم يتم حفظ كلمة المرور"
                                        "fr" -> "Chiffrement sécurisé indisponible sur cet appareil — mot de passe non enregistré"
                                        else -> "Secure Keystore encryption unavailable on this device — password was not saved"
                                    }
                                }
                                Toast.makeText(context, toastMsg, Toast.LENGTH_LONG).show()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = BluePrimary),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Save, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(strings.saveCredentials)
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surface)
                        .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(strings.autoEnterCredsTitle, fontWeight = FontWeight.Bold, color = colors.onSurface, fontSize = 14.sp)
                            Text(strings.autoEnterCredsDesc, fontSize = 11.sp, color = colors.onSurfaceVariant, lineHeight = 15.sp)
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = autoEnterCreds,
                            onCheckedChange = {
                                autoEnterCreds = it
                                prefs.autoLoginOnlyEnabled = it
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = BlueAccent)
                        )
                    }
                }
            }

            SettingsPage.Scheduler -> {
                SettingsSubPageHeader(
                    title = labelScheduler,
                    onBack = onBackFromSubPage,
                    colors = colors
                )

                // 1. Terminate Auto Assistant Toggle at the top
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surface)
                        .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(strings.terminateAssistantTitle, fontWeight = FontWeight.Bold, color = colors.onSurface, fontSize = 14.sp)
                            Text(strings.terminateAssistantDesc, fontSize = 11.sp, color = colors.onSurfaceVariant, lineHeight = 15.sp)
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = terminateAssistant,
                            onCheckedChange = {
                                terminateAssistant = it
                                prefs.terminateAutoAssistant = it
                                if (!it) {
                                    BookingScheduler.scheduleDailyBooking(context)
                                }
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = OrangeMeal)
                        )
                    }
                }

                // 1b. Take a Break (Holiday Pause) directly below Terminate Auto Assistant
                com.mealbooker.app.ui.components.TakeABreakCard(
                    prefs = prefs,
                    langCode = currentLangCode,
                    colors = colors
                )

                val schedHowToNote = when (currentLangCode) {
                    "ar" -> "اختر أيام الأسبوع التي تريد الحجز التلقائي فيها، واضبط الأوقات والمحاولات كما يناسبك، ودع ميلو يتكفل بالباقي."
                    "fr" -> "Choisissez les jours où la réservation auto doit tourner, ajustez vos horaires et tentatives, et laissez Mello s'occuper du reste."
                    else -> "Pick the weekdays you want auto-booking to run, customize your times & retries, and let Mello handle the rest."
                }
                Text(
                    schedHowToNote,
                    fontSize = 11.5.sp,
                    color = colors.onSurfaceVariant,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )

                // 2. Weekly Weekday Cards (no dates, blue only when scheduler is ON for that weekday)
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    itemsIndexed(strings.daysShort) { index, shortDayName ->
                        val isSelected = index == selectedSchedDayIndex
                        val cfg = dayConfigs[index]
                        val isOn = cfg.enabled

                        val bgColor = when {
                            isOn && isSelected -> BluePrimary
                            isOn -> BlueSubtle
                            isSelected -> colors.surfaceVariant
                            else -> colors.surface
                        }
                        val borderColor = when {
                            isOn && isSelected -> BlueLight
                            isOn -> BlueAccent.copy(alpha = 0.75f)
                            isSelected -> colors.onSurface.copy(alpha = 0.65f)
                            else -> colors.outline
                        }
                        val textColor = when {
                            isOn && isSelected -> Color.White
                            isOn -> BlueLight
                            else -> colors.onSurface
                        }
                        val dotColor = when {
                            !isOn -> Color.Transparent
                            isSelected -> Color.White
                            else -> BlueAccent
                        }

                        Box(
                            modifier = Modifier
                                .width(52.dp)
                                .height(54.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(bgColor)
                                .border(
                                    BorderStroke(if (isSelected || isOn) 1.5.dp else 1.dp, borderColor),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { selectedSchedDayIndex = index },
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    shortDayName,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textColor
                                )
                                Spacer(modifier = Modifier.height(5.dp))
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                            }
                        }
                    }
                }

                // 3. Per-Day Scheduler Configuration Card
                val selectedCfg = dayConfigs[selectedSchedDayIndex]
                val selectedDayName = strings.days.getOrElse(selectedSchedDayIndex) { "" }

                val enableDayTitle = when (currentLangCode) {
                    "ar" -> "تفعيل المُجدول ليوم $selectedDayName"
                    "fr" -> "Activer pour $selectedDayName"
                    else -> "Enable for $selectedDayName"
                }
                val startTimeTitle = when (currentLangCode) {
                    "ar" -> "وقت بدء الحجز التلقائي"
                    "fr" -> "Heure de début"
                    else -> "Auto-Book Start Time"
                }
                val retryCountLabel = when (currentLangCode) {
                    "ar" -> "عدد محاولات الإعادة عند الفشل / انقطاع النت"
                    "fr" -> "Nombre de tentatives si échec"
                    else -> "Retries on Failure / No Internet"
                }
                val retryGapLabel = when (currentLangCode) {
                    "ar" -> "الفاصل الزمني بين المحاولات"
                    "fr" -> "Intervalle entre tentatives"
                    else -> "Time Gap Between Retries"
                }
                val alarmDayTitle = when (currentLangCode) {
                    "ar" -> "تفعيل المنبه لهذا اليوم"
                    "fr" -> "Activer l'alarme ce jour"
                    else -> "Enable Alarm for This Day"
                }
                val reminderDayTitle = when (currentLangCode) {
                    "ar" -> "تفعيل التذكيرات لهذا اليوم"
                    "fr" -> "Activer les rappels ce jour"
                    else -> "Enable Reminders for This Day"
                }
                val reminderRepeatLabel = when (currentLangCode) {
                    "ar" -> "عدد مرات تكرار التذكير"
                    "fr" -> "Répétitions du rappel"
                    else -> "Reminder Repeat Count"
                }
                val reminderGapLabel = when (currentLangCode) {
                    "ar" -> "تكرار التذكير كل"
                    "fr" -> "Fréquence du rappel"
                    else -> "Repeat Reminder Every"
                }
                val alarmStartLabel = when (currentLangCode) {
                    "ar" -> "وقت بدء المنبه"
                    "fr" -> "Heure de l'alarme"
                    else -> "Alarm Start Time"
                }
                val alarmSnoozeLabel = when (currentLangCode) {
                    "ar" -> "مدة غفوة المنبه"
                    "fr" -> "Durée de répétition (Snooze)"
                    else -> "Alarm Snooze Time"
                }
                val reminderStartLabel = when (currentLangCode) {
                    "ar" -> "وقت بدء التذكيرات"
                    "fr" -> "Heure de début des rappels"
                    else -> "Reminder Start Time"
                }
                val openNotifsLabel = when (currentLangCode) {
                    "ar" -> "إعدادات الإشعارات والأصوات"
                    "fr" -> "Paramètres des Notifications"
                    else -> "Notifications Settings"
                }
                val carryOverNote = when (currentLangCode) {
                    "ar" -> "إذا لم يتم تأكيد التذاكر في بروقرس بعد انتهاء المحاولات، يتم ترحيل المهمة تلقائياً لليوم التالي مؤقتاً حتى لو كان معطلاً."
                    "fr" -> "Si les tickets ne sont pas confirmés après les tentatives, la tâche est automatiquement reportée au lendemain même s'il est désactivé."
                    else -> "If reservations aren't verified in Tickets after retries, the task automatically carries over to the next day even if that day is OFF."
                }

                fun formatGap(minutes: Int): String {
                    val h = minutes / 60
                    val m = minutes % 60
                    return when {
                        h > 0 && m > 0 -> "${h}h ${m}m"
                        h > 0 -> "${h}h"
                        else -> "${m}m"
                    }
                }

                val cutoffMin = 23 * 60 + 55
                val startMinTotal = selectedCfg.startHour * 60 + selectedCfg.startMinute
                val remainingBeforeMidnight = (cutoffMin - startMinTotal).coerceAtLeast(0)
                val maxSafeRetryCount = if (selectedCfg.retryGapMinutes >= 5) (remainingBeforeMidnight / selectedCfg.retryGapMinutes).coerceAtMost(10) else 0
                val maxSafeRetryGap = if (selectedCfg.retryCount > 0) (remainingBeforeMidnight / selectedCfg.retryCount) else remainingBeforeMidnight
                val lastRetryMin = startMinTotal + selectedCfg.retryCount * selectedCfg.retryGapMinutes
                val safeZoneText = if (selectedCfg.retryCount > 0 && remainingBeforeMidnight >= 5) {
                    val lh = (lastRetryMin / 60).coerceAtMost(23)
                    val lm = lastRetryMin % 60
                    val lastStr = String.format("%02d:%02d", lh, lm)
                    val maxGapStr = formatGap(maxSafeRetryGap)
                    when (currentLangCode) {
                        "ar" -> "النطاق الآمن قبل 12:00 ص: آخر محاولة $lastStr (أقصى فاصل $maxGapStr)"
                        "fr" -> "Zone sûre avant 00:00 : dernier essai à $lastStr (écart max $maxGapStr)"
                        else -> "Safe zone before 12:00 AM: last retry at $lastStr (max gap $maxGapStr)"
                    }
                } else {
                    when (currentLangCode) {
                        "ar" -> "لا توجد محاولات إعادة قبل 12:00 منتصف الليل"
                        "fr" -> "Aucune tentative avant 00:00"
                        else -> "No retries scheduled before 12:00 AM"
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surface)
                        .border(
                            BorderStroke(1.dp, if (selectedCfg.enabled) BlueAccent.copy(alpha = 0.45f) else colors.outline),
                            RoundedCornerShape(14.dp)
                        )
                        .padding(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        // Top of list: Enable toggle for this weekday
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(enableDayTitle, fontWeight = FontWeight.Bold, color = colors.onSurface, fontSize = 14.sp)
                                Text(
                                    if (selectedCfg.enabled) strings.active else strings.off,
                                    fontSize = 11.sp,
                                    color = if (selectedCfg.enabled) BlueLight else colors.onSurfaceVariant,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Switch(
                                checked = selectedCfg.enabled,
                                onCheckedChange = { checked ->
                                    updateDayConfig(selectedCfg.copy(enabled = checked))
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = BlueAccent)
                            )
                        }

                        if (selectedCfg.enabled) {
                            HorizontalDivider(color = colors.outline, thickness = 1.dp)

                            // Smart Day Preset Selector (Default / Current Day Custom / Other Configured Days)
                            var presetMenuExpanded by remember(selectedCfg.dayOfWeek) { mutableStateOf(false) }
                            val defaultTemplate = remember(selectedCfg.dayOfWeek) {
                                SecurePreferences.DaySchedulerConfig(dayOfWeek = selectedCfg.dayOfWeek, enabled = true)
                            }
                            val defaultPresetName = when (currentLangCode) {
                                "ar" -> "افتراضي"
                                "fr" -> "Par défaut"
                                else -> "Default"
                            }
                            val presetRowLabel = when (currentLangCode) {
                                "ar" -> "الإعداد المسبق"
                                "fr" -> "Préréglage"
                                else -> "Preset"
                            }
                            fun presetSummary(c: SecurePreferences.DaySchedulerConfig): String {
                                val st = String.format("%02d:%02d", c.startHour, c.startMinute)
                                val rem = if (c.reminderEnabled) String.format("%02d:%02d", c.reminderHour, c.reminderMinute) else "OFF"
                                return "$st • ${c.retryCount}× • Rem $rem"
                            }
                            val currentDayName = strings.days.getOrElse(selectedSchedDayIndex) { "" }
                            val ownSavedCustom = customPresets[selectedCfg.dayOfWeek]
                            val savedSource = presetSources[selectedCfg.dayOfWeek] ?: "default"
                            val activePresetLabel = when {
                                savedSource == "default" && samePresetValues(selectedCfg, defaultTemplate) -> defaultPresetName
                                savedSource.startsWith("day_") -> {
                                    val srcDow = savedSource.removePrefix("day_").toIntOrNull()
                                    val srcCfg = srcDow?.let { customPresets[it] ?: dayConfigs.firstOrNull { d -> d.dayOfWeek == it } }
                                    if (srcDow != null && srcCfg != null && samePresetValues(selectedCfg, srcCfg)) {
                                        strings.days.getOrElse((srcDow - 1).coerceIn(0, 6)) { currentDayName }
                                    } else if (samePresetValues(selectedCfg, defaultTemplate)) {
                                        defaultPresetName
                                    } else {
                                        currentDayName
                                    }
                                }
                                samePresetValues(selectedCfg, defaultTemplate) -> defaultPresetName
                                else -> currentDayName
                            }
                            // Other ENABLED days that have a saved custom preset (disabled days are hidden, never deleted!)
                            val otherDayPresets = dayConfigs.mapNotNull { other ->
                                if (other.dayOfWeek == selectedCfg.dayOfWeek || !other.enabled) return@mapNotNull null
                                val savedOther = customPresets[other.dayOfWeek] ?: return@mapNotNull null
                                if (samePresetValues(savedOther, defaultTemplate)) return@mapNotNull null
                                other.dayOfWeek to savedOther
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Tune, contentDescription = null, tint = EmeraldLight, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(presetRowLabel, color = colors.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                                Box {
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(colors.background)
                                            .border(BorderStroke(1.dp, EmeraldLight.copy(alpha = 0.45f)), RoundedCornerShape(8.dp))
                                            .clickable { presetMenuExpanded = true }
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            activePresetLabel,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = EmeraldLight
                                        )
                                        Icon(
                                            Icons.Default.ArrowDropDown,
                                            contentDescription = null,
                                            tint = EmeraldLight,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = presetMenuExpanded,
                                        onDismissRequest = { presetMenuExpanded = false },
                                        modifier = Modifier.background(colors.surface)
                                    ) {
                                        // 1. Default preset (never overwritten by edits!)
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(
                                                        if (activePresetLabel == defaultPresetName) "$defaultPresetName ✓" else defaultPresetName,
                                                        fontWeight = if (activePresetLabel == defaultPresetName) FontWeight.Bold else FontWeight.Medium,
                                                        color = if (activePresetLabel == defaultPresetName) EmeraldLight else colors.onSurface,
                                                        fontSize = 13.sp
                                                    )
                                                    Text(presetSummary(defaultTemplate), fontSize = 10.5.sp, color = colors.onSurfaceVariant)
                                                }
                                            },
                                            onClick = {
                                                updateDayConfig(defaultTemplate, explicitPresetSource = "default")
                                                presetMenuExpanded = false
                                            }
                                        )
                                        // 2. Current day's own saved custom preset (ALWAYS kept even after switching to Default!)
                                        if (ownSavedCustom != null && !samePresetValues(ownSavedCustom, defaultTemplate)) {
                                            val isOwnSelected = activePresetLabel == currentDayName
                                            DropdownMenuItem(
                                                text = {
                                                    Column {
                                                        Text(
                                                            if (isOwnSelected) "$currentDayName ✓" else currentDayName,
                                                            fontWeight = if (isOwnSelected) FontWeight.Bold else FontWeight.Medium,
                                                            color = if (isOwnSelected) EmeraldLight else colors.onSurface,
                                                            fontSize = 13.sp
                                                        )
                                                        Text(presetSummary(ownSavedCustom), fontSize = 10.5.sp, color = colors.onSurfaceVariant)
                                                    }
                                                },
                                                onClick = {
                                                    updateDayConfig(
                                                        ownSavedCustom.copy(dayOfWeek = selectedCfg.dayOfWeek, enabled = true),
                                                        explicitPresetSource = "custom"
                                                    )
                                                    presetMenuExpanded = false
                                                }
                                            )
                                        }
                                        // 3. Other enabled days' saved custom presets
                                        otherDayPresets.forEach { (otherDow, otherPreset) ->
                                            val otherName = strings.days.getOrElse((otherDow - 1).coerceIn(0, 6)) { "" }
                                            val isSelected = activePresetLabel == otherName
                                            DropdownMenuItem(
                                                text = {
                                                    Column {
                                                        Text(
                                                            if (isSelected) "$otherName ✓" else otherName,
                                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                            color = if (isSelected) EmeraldLight else colors.onSurface,
                                                            fontSize = 13.sp
                                                        )
                                                        Text(presetSummary(otherPreset), fontSize = 10.5.sp, color = colors.onSurfaceVariant)
                                                    }
                                                },
                                                onClick = {
                                                    val copied = otherPreset.copy(dayOfWeek = selectedCfg.dayOfWeek, enabled = true)
                                                    updateDayConfig(copied, explicitPresetSource = "day_$otherDow")
                                                    presetMenuExpanded = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(color = colors.outline, thickness = 1.dp)

                            // Start time
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { timePickerTarget = SchedulerTimeTarget.AutoBook }
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.AccessTime, contentDescription = null, tint = BlueLight, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(startTimeTitle, color = colors.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                                Text(
                                    String.format("%02d:%02d", selectedCfg.startHour, selectedCfg.startMinute),
                                    fontWeight = FontWeight.Bold,
                                    color = BlueLight,
                                    fontSize = 16.sp
                                )
                            }

                            HorizontalDivider(color = colors.outline, thickness = 1.dp)

                            // Retries count (clamped to safe zone before 12 AM)
                            SchedulerStepperRow(
                                label = retryCountLabel,
                                valueText = "${selectedCfg.retryCount}×",
                                canDecrement = selectedCfg.retryCount > 0,
                                canIncrement = selectedCfg.retryCount < 10 && remainingBeforeMidnight >= 5 && (selectedCfg.retryCount + 1) * 5 <= remainingBeforeMidnight,
                                colors = colors,
                                onDecrement = { updateDayConfig(selectedCfg.copy(retryCount = (selectedCfg.retryCount - 1).coerceAtLeast(0))) },
                                onIncrement = { updateDayConfig(selectedCfg.copy(retryCount = (selectedCfg.retryCount + 1).coerceAtMost(10))) }
                            )

                            // Retry gap (clamped to safe zone before 12 AM)
                            SchedulerStepperRow(
                                label = retryGapLabel,
                                valueText = formatGap(selectedCfg.retryGapMinutes),
                                canDecrement = selectedCfg.retryGapMinutes > 5,
                                canIncrement = selectedCfg.retryCount > 0 && selectedCfg.retryGapMinutes < maxSafeRetryGap.coerceAtMost(360),
                                colors = colors,
                                onDecrement = {
                                    val step = if (selectedCfg.retryGapMinutes <= 60) 15 else 30
                                    val nextGap = (selectedCfg.retryGapMinutes - step).coerceAtLeast(5)
                                    updateDayConfig(selectedCfg.copy(retryGapMinutes = nextGap))
                                },
                                onIncrement = {
                                    val step = if (selectedCfg.retryGapMinutes < 60) 15 else 30
                                    val nextGap = (selectedCfg.retryGapMinutes + step).coerceAtMost(maxSafeRetryGap.coerceAtMost(360))
                                    updateDayConfig(selectedCfg.copy(retryGapMinutes = nextGap))
                                }
                            )

                            Text(
                                safeZoneText,
                                fontSize = 11.sp,
                                color = BlueLight,
                                fontWeight = FontWeight.Medium
                            )

                            HorizontalDivider(color = colors.outline, thickness = 1.dp)

                            // Alarm toggle for this day
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.Alarm, contentDescription = null, tint = if (selectedCfg.alarmEnabled) BlueLight else colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(alarmDayTitle, color = colors.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                                Switch(
                                    checked = selectedCfg.alarmEnabled,
                                    onCheckedChange = { updateDayConfig(selectedCfg.copy(alarmEnabled = it)) },
                                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = BlueAccent)
                                )
                            }

                            if (selectedCfg.alarmEnabled) {
                                val alarmStartMin = selectedCfg.alarmHour * 60 + selectedCfg.alarmMinute
                                val maxSafeSnooze = (cutoffMin - alarmStartMin).coerceAtLeast(5)
                                val snoozeAtMin = (alarmStartMin + selectedCfg.alarmSnoozeMinutes).coerceAtMost(cutoffMin)
                                val snoozeAtStr = String.format("%02d:%02d", snoozeAtMin / 60, snoozeAtMin % 60)
                                val snoozeSafeText = when (currentLangCode) {
                                    "ar" -> "الغفوة عند $snoozeAtStr (الحد الأقصى ${formatGap(maxSafeSnooze)} قبل 12:00 ص)"
                                    "fr" -> "Rappel à $snoozeAtStr (max ${formatGap(maxSafeSnooze)} avant 00:00)"
                                    else -> "Snooze at $snoozeAtStr (max ${formatGap(maxSafeSnooze)} before 12:00 AM)"
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { timePickerTarget = SchedulerTimeTarget.Alarm }
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(alarmStartLabel, color = colors.onSurfaceVariant, fontSize = 12.5.sp)
                                    Text(
                                        String.format("%02d:%02d", selectedCfg.alarmHour, selectedCfg.alarmMinute),
                                        fontWeight = FontWeight.Bold,
                                        color = BlueLight,
                                        fontSize = 15.sp
                                    )
                                }

                                SchedulerStepperRow(
                                    label = alarmSnoozeLabel,
                                    valueText = formatGap(selectedCfg.alarmSnoozeMinutes),
                                    canDecrement = selectedCfg.alarmSnoozeMinutes > 5,
                                    canIncrement = selectedCfg.alarmSnoozeMinutes < maxSafeSnooze,
                                    colors = colors,
                                    onDecrement = {
                                        val step = when {
                                            selectedCfg.alarmSnoozeMinutes <= 30 -> 5
                                            selectedCfg.alarmSnoozeMinutes <= 60 -> 15
                                            else -> 30
                                        }
                                        updateDayConfig(selectedCfg.copy(alarmSnoozeMinutes = (selectedCfg.alarmSnoozeMinutes - step).coerceAtLeast(5)))
                                    },
                                    onIncrement = {
                                        val step = when {
                                            selectedCfg.alarmSnoozeMinutes < 30 -> 5
                                            selectedCfg.alarmSnoozeMinutes < 60 -> 15
                                            else -> 30
                                        }
                                        updateDayConfig(selectedCfg.copy(alarmSnoozeMinutes = (selectedCfg.alarmSnoozeMinutes + step).coerceAtMost(maxSafeSnooze)))
                                    }
                                )

                                Text(
                                    snoozeSafeText,
                                    fontSize = 11.sp,
                                    color = BlueLight,
                                    fontWeight = FontWeight.Medium
                                )
                            }

                            HorizontalDivider(color = colors.outline, thickness = 1.dp)

                            // Reminders toggle for this day
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = if (selectedCfg.reminderEnabled) BlueLight else colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(reminderDayTitle, color = colors.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                                Switch(
                                    checked = selectedCfg.reminderEnabled,
                                    onCheckedChange = { updateDayConfig(selectedCfg.copy(reminderEnabled = it)) },
                                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = BlueAccent)
                                )
                            }

                            if (selectedCfg.reminderEnabled) {
                                val remRemaining = (cutoffMin - (selectedCfg.reminderHour * 60 + selectedCfg.reminderMinute)).coerceAtLeast(0)
                                val maxSafeRemGap = if (selectedCfg.reminderRepeatCount > 0) (remRemaining / selectedCfg.reminderRepeatCount) else remRemaining

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { timePickerTarget = SchedulerTimeTarget.Reminder }
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(reminderStartLabel, color = colors.onSurfaceVariant, fontSize = 12.5.sp)
                                    Text(
                                        String.format("%02d:%02d", selectedCfg.reminderHour, selectedCfg.reminderMinute),
                                        fontWeight = FontWeight.Bold,
                                        color = BlueLight,
                                        fontSize = 15.sp
                                    )
                                }

                                SchedulerStepperRow(
                                    label = reminderRepeatLabel,
                                    valueText = "${selectedCfg.reminderRepeatCount}×",
                                    canDecrement = selectedCfg.reminderRepeatCount > 1,
                                    canIncrement = selectedCfg.reminderRepeatCount < 10 && remRemaining >= 5 && (selectedCfg.reminderRepeatCount + 1) * 5 <= remRemaining,
                                    colors = colors,
                                    onDecrement = { updateDayConfig(selectedCfg.copy(reminderRepeatCount = (selectedCfg.reminderRepeatCount - 1).coerceAtLeast(1))) },
                                    onIncrement = { updateDayConfig(selectedCfg.copy(reminderRepeatCount = (selectedCfg.reminderRepeatCount + 1).coerceAtMost(10))) }
                                )

                                SchedulerStepperRow(
                                    label = reminderGapLabel,
                                    valueText = formatGap(selectedCfg.reminderIntervalMinutes),
                                    canDecrement = selectedCfg.reminderIntervalMinutes > 5,
                                    canIncrement = selectedCfg.reminderRepeatCount > 0 && selectedCfg.reminderIntervalMinutes < maxSafeRemGap.coerceAtMost(240),
                                    colors = colors,
                                    onDecrement = {
                                        val step = if (selectedCfg.reminderIntervalMinutes <= 60) 15 else 30
                                        updateDayConfig(selectedCfg.copy(reminderIntervalMinutes = (selectedCfg.reminderIntervalMinutes - step).coerceAtLeast(5)))
                                    },
                                    onIncrement = {
                                        val step = if (selectedCfg.reminderIntervalMinutes < 60) 15 else 30
                                        updateDayConfig(selectedCfg.copy(reminderIntervalMinutes = (selectedCfg.reminderIntervalMinutes + step).coerceAtMost(maxSafeRemGap.coerceAtMost(240))))
                                    }
                                )
                            }

                            HorizontalDivider(color = colors.outline, thickness = 1.dp)

                            Text(
                                carryOverNote,
                                fontSize = 11.sp,
                                color = colors.onSurfaceVariant,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }

                // 4. Button to open Notifications Settings page
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surface)
                        .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(12.dp))
                        .clickable { onPageChange(SettingsPage.Notifications) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Notifications, contentDescription = null, tint = BlueLight, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(openNotifsLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }

            SettingsPage.AppAccess -> {
                SettingsSubPageHeader(
                    title = labelAccess,
                    onBack = onBackFromSubPage,
                    colors = colors
                )

                val requiredReady = isAccessibilityOn && isOverlayGranted
                val allReady = requiredReady && isBatteryWhitelisted && isDndGranted

                val bannerBg = when {
                    !requiredReady -> RedErrorBg
                    allReady -> EmeraldSubtle
                    else -> BlueSubtle
                }
                val bannerBorder = when {
                    !requiredReady -> RedError.copy(alpha = 0.35f)
                    allReady -> EmeraldAccent.copy(alpha = 0.35f)
                    else -> BlueAccent.copy(alpha = 0.35f)
                }
                val bannerDot = when {
                    !requiredReady -> RedError
                    allReady -> EmeraldAccent
                    else -> BlueLight
                }
                val bannerTitle = when {
                    !requiredReady -> when (currentLangCode) {
                        "ar" -> "صلاحيات أساسية مطلوبة"
                        "fr" -> "Accès essentiels manquants"
                        else -> "Required Access Missing"
                    }
                    allReady -> when (currentLangCode) {
                        "ar" -> "كل الصلاحيات مفعلة — أنت جاهز تماماً"
                        "fr" -> "Tout est activé — vous êtes prêt"
                        else -> "All Access Enabled — You're Good to Go"
                    }
                    else -> when (currentLangCode) {
                        "ar" -> "الأساسيات مفعلة — يُفضل تفعيل الإضافات"
                        "fr" -> "Essentiels actifs — options recommandées"
                        else -> "Core Ready — Recommended Access Optional"
                    }
                }
                val bannerDesc = when {
                    !requiredReady -> when (currentLangCode) {
                        "ar" -> "يرجى تفعيل خدمة إمكانية الوصول والعرض فوق التطبيقات لتشغيل الحجز التلقائي."
                        "fr" -> "Activez l'accessibilité et la superposition d'écran pour lancer l'automatisation."
                        else -> "Enable Accessibility Service and Display Over Other Apps so auto-booking can run."
                    }
                    allReady -> when (currentLangCode) {
                        "ar" -> "البطارية وعدم الإزعاج وإمكانية الوصول كلها مهيأة لأفضل أداء."
                        "fr" -> "Batterie, Ne pas déranger et accessibilité sont configurés de manière optimale."
                        else -> "Battery, Do Not Disturb, Accessibility & Overlay are all configured."
                    }
                    else -> when (currentLangCode) {
                        "ar" -> "يُفضل تفعيل صلاحية عدم الإزعاج واستثناء البطارية لعمل أكثر استقراراً بدون إشعارات منبثقة."
                        "fr" -> "Il est recommandé d'activer Ne pas déranger et l'exemption de batterie pour plus de fiabilité."
                        else -> "It's best to also enable Do Not Disturb & Battery Exemption for uninterrupted runs."
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(bannerBg)
                        .border(BorderStroke(1.dp, bannerBorder), RoundedCornerShape(12.dp))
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
                                .background(bannerDot)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                bannerTitle,
                                fontWeight = FontWeight.SemiBold,
                                color = bannerDot,
                                fontSize = 12.sp
                            )
                            Text(
                                bannerDesc,
                                fontSize = 11.sp,
                                color = colors.onSurfaceVariant,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }

                val batteryTitle = when (currentLangCode) {
                    "ar" -> "تجاهل تحسين البطارية"
                    "fr" -> "Exemption de batterie"
                    else -> "Battery Optimization Exemption"
                }
                val batteryDesc = when (currentLangCode) {
                    "ar" -> "يمنع النظام من إيقاف المجدول في الخلفية"
                    "fr" -> "Empêche le système d'arrêter le planificateur"
                    else -> "Keeps scheduled bookings running reliably in background"
                }
                val dndTitle = when (currentLangCode) {
                    "ar" -> "صلاحية عدم الإزعاج"
                    "fr" -> "Accès Ne pas déranger"
                    else -> "Do Not Disturb Access"
                }
                val dndDesc = when (currentLangCode) {
                    "ar" -> "حجب الإشعارات المنبثقة مؤقتاً أثناء الحجز"
                    "fr" -> "Masque les bannières pendant la réservation"
                    else -> "Temporarily blocks heads-up banners while booking"
                }
                val a11yTitle = when (currentLangCode) {
                    "ar" -> "خدمة إمكانية الوصول"
                    "fr" -> "Service d'accessibilité"
                    else -> "Accessibility Service"
                }
                val a11yDesc = when (currentLangCode) {
                    "ar" -> "مطلوبة لتشغيل مساعد الحجز التلقائي في بروقرس"
                    "fr" -> "Requis pour automatiser PROGRES"
                    else -> "Required for PROGRES booking automation"
                }
                val overlayTitle = when (currentLangCode) {
                    "ar" -> "العرض فوق التطبيقات الأخرى"
                    "fr" -> "Superposition d'écran"
                    else -> "Display Over Other Apps"
                }
                val overlayDesc = when (currentLangCode) {
                    "ar" -> "لعرض شريط الحالة وزر إكمال الحجز لاحقاً"
                    "fr" -> "Affiche la barre d'état et le bouton d'arrêt"
                    else -> "Shows live HUD status & Continue Later button"
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surface)
                        .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        AccessToggleRow(
                            icon = Icons.Default.BatteryChargingFull,
                            title = batteryTitle,
                            subtitle = batteryDesc,
                            checked = isBatteryWhitelisted,
                            colors = colors,
                            onToggle = {
                                if (!isBatteryWhitelisted) {
                                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                        data = Uri.parse("package:${context.packageName}")
                                    }
                                    context.startActivity(intent)
                                } else {
                                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                }
                            }
                        )

                        HorizontalDivider(color = colors.outline, thickness = 1.dp)

                        AccessToggleRow(
                            icon = Icons.Default.NotificationsOff,
                            title = dndTitle,
                            subtitle = dndDesc,
                            checked = isDndGranted,
                            colors = colors,
                            onToggle = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                                }
                            }
                        )

                        HorizontalDivider(color = colors.outline, thickness = 1.dp)

                        AccessToggleRow(
                            icon = Icons.Default.AccessibilityNew,
                            title = a11yTitle,
                            subtitle = a11yDesc,
                            checked = isAccessibilityOn,
                            colors = colors,
                            onToggle = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }
                        )

                        HorizontalDivider(color = colors.outline, thickness = 1.dp)

                        AccessToggleRow(
                            icon = Icons.Default.Layers,
                            title = overlayTitle,
                            subtitle = overlayDesc,
                            checked = isOverlayGranted,
                            colors = colors,
                            onToggle = {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                                context.startActivity(intent)
                            }
                        )
                    }
                }
            }

            SettingsPage.About -> {
                SettingsSubPageHeader(
                    title = labelAbout,
                    onBack = onBackFromSubPage,
                    colors = colors
                )

                val aboutLang = when {
                    currentLangCode.equals("ar", ignoreCase = true) -> "ar"
                    currentLangCode.equals("fr", ignoreCase = true) -> "fr"
                    currentLangCode.equals("en", ignoreCase = true) -> "en"
                    else -> when (java.util.Locale.getDefault().language.lowercase(java.util.Locale.US)) {
                        "ar" -> "ar"
                        "fr" -> "fr"
                        else -> "en"
                    }
                }
                fun trAbout(en: String, fr: String, ar: String): String = when (aboutLang) {
                    "ar" -> ar
                    "fr" -> fr
                    else -> en
                }

                val installedVersion = remember(context) {
                    com.mealbooker.app.data.update.MelloUpdateManager.getInstalledVersion(context)
                }
                val updateScope = rememberCoroutineScope()
                var checkingUpdate by remember { mutableStateOf(false) }
                var logoReplayTick by remember { mutableIntStateOf(0) }

                // 1. App Identity Hero with Tappable Animated Splash Logo
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = colors.surface,
                    border = BorderStroke(1.dp, BlueAccent.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(96.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(Color(0xFF061136))
                                .clickable { logoReplayTick++ },
                            contentAlignment = Alignment.Center
                        ) {
                            androidx.compose.ui.viewinterop.AndroidView(
                                factory = { ctx ->
                                    android.widget.ImageView(ctx).apply {
                                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                                        setImageResource(com.mealbooker.app.R.drawable.avd_mello_splash)
                                        (drawable as? android.graphics.drawable.Animatable)?.start()
                                    }
                                },
                                update = { iv ->
                                    if (logoReplayTick > 0) {
                                        iv.setImageResource(com.mealbooker.app.R.drawable.avd_mello_splash)
                                        (iv.drawable as? android.graphics.drawable.Animatable)?.start()
                                    }
                                },
                                modifier = Modifier.size(86.dp)
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "Mello",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface
                        )
                        Text(
                            text = trAbout(
                                "PROGRES Assistant · v$installedVersion",
                                "Assistant PROGRES · v$installedVersion",
                                "مساعد PROGRES · الإصدار $installedVersion"
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = BlueLight,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = trAbout(
                                "Built by Kurei · kurei.mello.app",
                                "Conçu par Kurei · kurei.mello.app",
                                "تطوير Kurei · kurei.mello.app"
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = trAbout(
                                "Smart open-source Android assistant for scheduling and automating university meal bookings on PROGRES — 100% local and encrypted on your device.",
                                "Assistant Android open source pour planifier et automatiser vos réservations de repas universitaires sur PROGRES — 100 % local et chiffré sur votre appareil.",
                                "مساعد أندرويد مفتوح المصدر لجدولة وأتمتة حجوزات وجبات الإطعام الجامعي على PROGRES — محلي ومشفّر بالكامل على جهازك."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            lineHeight = 18.sp
                        )
                    }
                }

                // 2. Check for Updates
                Surface(
                    onClick = {
                        if (checkingUpdate) return@Surface
                        checkingUpdate = true
                        updateScope.launch {
                            try {
                                com.mealbooker.app.data.update.MelloUpdateManager.checkForUpdates(context, userInitiated = true)
                            } finally {
                                checkingUpdate = false
                            }
                        }
                    },
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surface,
                    border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = BlueLight)
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (checkingUpdate) {
                                    trAbout("Checking...", "Vérification...", "جاري التحقق...")
                                } else {
                                    trAbout("Check for Updates", "Vérifier les mises à jour", "التحقق من التحديثات")
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface
                            )
                            Text(
                                text = trAbout(
                                    "Current version: v$installedVersion",
                                    "Version actuelle : v$installedVersion",
                                    "الإصدار الحالي: v$installedVersion"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                        if (checkingUpdate) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = BlueLight, modifier = Modifier.size(20.dp))
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = colors.onSurfaceVariant)
                        }
                    }
                }

                // 3. GitHub Source Code
                Surface(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Kurei1/Mello"))
                            )
                        }
                    },
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surface,
                    border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(Icons.Default.Code, contentDescription = null, tint = BlueLight)
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = trAbout("GitHub Source Code", "Code source GitHub", "الكود المصدري على GitHub"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface
                            )
                            Text(
                                text = "github.com/Kurei1/Mello",
                                style = MaterialTheme.typography.bodySmall,
                                color = BlueLight
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // 4. Privacy First
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surface,
                    border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = Color(0xFF34D399))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = trAbout("Privacy First", "Confidentialité avant tout", "الخصوصية أولاً"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurface
                            )
                            Text(
                                text = trAbout(
                                    "No ads. Your PROGRES login info is encrypted locally via Android Keystore and never leaves your device. Mello is unofficial (not affiliated with MESRS or ONOU), registers installs once (hashed IP, country), and sends diagnostic logs only with bug reports.",
                                    "Sans publicité. Vos identifiants PROGRES sont chiffrés localement via Android Keystore et ne quittent jamais votre appareil. Mello est non officiel (non affilié au MESRS ni à l'ONOU), enregistre l'installation une fois (IP hachée, pays) et n'envoie les journaux qu'avec les signalements de bugs.",
                                    "بدون إعلانات. بيانات دخولك لـ PROGRES مشفّرة محلياً عبر Android Keystore ولا تغادر جهازك أبداً. Mello تطبيق غير رسمي (غير تابع لـ MESRS أو ONOU)، يسجّل التثبيت مرة واحدة (IP مشفّر والبلد) ولا يرسل السجلات إلا مع بلاغات الأخطاء."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }

                // 5. License & Open-Source Credits
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surface,
                    border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Gavel, contentDescription = null, tint = BlueLight, modifier = Modifier.size(18.dp))
                            Text(
                                text = trAbout(
                                    "License & Open-Source Credits",
                                    "Licence et crédits Open Source",
                                    "الترخيص وحقوق المصادر المفتوحة"
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurface
                            )
                        }
                        Text(
                            text = trAbout(
                                "Licensed under the GNU General Public License v3.0 (GPL-3.0).",
                                "Sous licence GNU General Public License v3.0 (GPL-3.0).",
                                "مرخّص بموجب رخصة جنو العمومية الإصدار 3.0 (GPL-3.0)."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurface,
                            fontWeight = FontWeight.Medium
                        )
                        HorizontalDivider(color = colors.outline.copy(alpha = 0.25f), modifier = Modifier.padding(vertical = 4.dp))
                        Text(
                            text = trAbout(
                                "• AndroidX, Jetpack Compose & Material 3 — Apache 2.0\n" +
                                    "• Room Database & WorkManager — Apache 2.0\n" +
                                    "• AndroidX Security Crypto & Biometric — Apache 2.0\n" +
                                    "• Kotlin Coroutines — Apache 2.0",
                                "• AndroidX, Jetpack Compose et Material 3 — Apache 2.0\n" +
                                    "• Room Database et WorkManager — Apache 2.0\n" +
                                    "• AndroidX Security Crypto et Biometric — Apache 2.0\n" +
                                    "• Kotlin Coroutines — Apache 2.0",
                                "• AndroidX و Jetpack Compose و Material 3 — Apache 2.0\n" +
                                    "• Room Database و WorkManager — Apache 2.0\n" +
                                    "• AndroidX Security Crypto و Biometric — Apache 2.0\n" +
                                    "• Kotlin Coroutines — Apache 2.0"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            lineHeight = 18.sp
                        )
                    }
                }
            }

            SettingsPage.ExtractedData -> {
                SettingsSubPageHeader(
                    title = labelExtractedData,
                    onBack = { onPageChange(SettingsPage.Appearance) },
                    colors = colors
                )

                var restLang by remember { mutableStateOf(prefs.progresLangRestaurants) }
                var mealLang by remember { mutableStateOf(prefs.progresLangMeals) }
                var dayLang by remember { mutableStateOf(prefs.progresLangDays) }
                val calibrationStore = remember { com.mealbooker.app.service.CalibrationStore(context) }
                val sampleRawRest = remember(calibrationStore.cachedRestaurantsOrdered) {
                    calibrationStore.cachedRestaurantsOrdered.firstOrNull() ?: "الإقامة الجامعية المطعم المركزي"
                }

                val infoDesc = when (currentLangCode) {
                    "ar" -> "اختر لغة العرض لكل عنصر مستخرج من بروقرس بشكل مستقل دون تغيير لغة التطبيق أو اتجاه الواجهة."
                    "fr" -> "Choisissez indépendamment la langue d'affichage pour chaque donnée extraite de PROGRES sans changer la langue de l'application."
                    else -> "Pick the display language independently for each PROGRES data element (AR / EN / FR) without changing Mello's app language or layout."
                }
                Text(
                    text = infoDesc,
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                    lineHeight = 17.sp
                )

                val restTitle = when (currentLangCode) {
                    "ar" -> "أسماء المطاعم"
                    "fr" -> "Noms des restaurants"
                    else -> "Restaurant Names"
                }
                val mealTitle = when (currentLangCode) {
                    "ar" -> "أسماء الوجبات"
                    "fr" -> "Noms des repas"
                    else -> "Meal Names"
                }
                val dayTitle = when (currentLangCode) {
                    "ar" -> "أسماء الأيام والتواريخ"
                    "fr" -> "Jours et dates"
                    else -> "Days & Dates"
                }

                val restPreview = ProgresDataFormatter.formatRestaurantOrDirectorate(sampleRawRest, restLang)
                val mealPreview = listOf(
                    com.mealbooker.app.actions.MealKind.BREAKFAST,
                    com.mealbooker.app.actions.MealKind.LUNCH,
                    com.mealbooker.app.actions.MealKind.DINNER
                ).joinToString(" · ") { ProgresDataFormatter.formatMeal(it, mealLang) }
                val dayPreview = ProgresDataFormatter.formatFullDate(
                    dayOfWeek1Sun = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK),
                    dayOfMonth = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH),
                    month1Based = java.util.Calendar.getInstance().get(java.util.Calendar.MONTH) + 1,
                    targetLang = dayLang
                )

                ExtractedDataLangCard(
                    title = restTitle,
                    preview = restPreview,
                    selectedLang = restLang,
                    colors = colors,
                    onSelectLang = { lang ->
                        restLang = lang
                        prefs.progresLangRestaurants = lang
                    }
                )
                ExtractedDataLangCard(
                    title = mealTitle,
                    preview = mealPreview,
                    selectedLang = mealLang,
                    colors = colors,
                    onSelectLang = { lang ->
                        mealLang = lang
                        prefs.progresLangMeals = lang
                    }
                )
                ExtractedDataLangCard(
                    title = dayTitle,
                    preview = dayPreview,
                    selectedLang = dayLang,
                    colors = colors,
                    onSelectLang = { lang ->
                        dayLang = lang
                        prefs.progresLangDays = lang
                    }
                )
            }

            SettingsPage.Notifications, SettingsPage.Feedback, SettingsPage.Support -> Unit
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    timePickerTarget?.let { target ->
        val activeCfg = dayConfigs[selectedSchedDayIndex]
        val (initH, initM, dialogTitle) = when (target) {
            SchedulerTimeTarget.AutoBook -> Triple(activeCfg.startHour, activeCfg.startMinute, strings.scheduledRunTime)
            SchedulerTimeTarget.Alarm -> Triple(
                activeCfg.alarmHour,
                activeCfg.alarmMinute,
                when (currentLangCode) {
                    "ar" -> "وقت بدء المنبه"
                    "fr" -> "Heure de l'alarme"
                    else -> "Alarm Start Time"
                }
            )
            SchedulerTimeTarget.Reminder -> Triple(
                activeCfg.reminderHour,
                activeCfg.reminderMinute,
                when (currentLangCode) {
                    "ar" -> "وقت بدء التذكيرات"
                    "fr" -> "Heure de début des rappels"
                    else -> "Reminder Start Time"
                }
            )
        }
        val timePickerState = rememberTimePickerState(
            initialHour = initH,
            initialMinute = initM,
            is24Hour = true
        )

        AlertDialog(
            onDismissRequest = { timePickerTarget = null },
            title = { Text(dialogTitle) },
            text = { TimePicker(state = timePickerState) },
            confirmButton = {
                TextButton(onClick = {
                    val updated = when (target) {
                        SchedulerTimeTarget.AutoBook -> activeCfg.copy(
                            startHour = timePickerState.hour,
                            startMinute = timePickerState.minute
                        )
                        SchedulerTimeTarget.Alarm -> activeCfg.copy(
                            alarmHour = timePickerState.hour,
                            alarmMinute = timePickerState.minute
                        )
                        SchedulerTimeTarget.Reminder -> activeCfg.copy(
                            reminderHour = timePickerState.hour,
                            reminderMinute = timePickerState.minute
                        )
                    }
                    updateDayConfig(updated)
                    timePickerTarget = null
                }) {
                    Text(
                        when (currentLangCode) {
                            "ar" -> "موافق"
                            "fr" -> "OK"
                            else -> "OK"
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { timePickerTarget = null }) {
                    Text(
                        when (currentLangCode) {
                            "ar" -> "إلغاء"
                            "fr" -> "Annuler"
                            else -> "Cancel"
                        }
                    )
                }
            }
        )
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

@Composable
private fun ExtractedDataLangCard(
    title: String,
    preview: String,
    selectedLang: String,
    colors: ColorScheme,
    onSelectLang: (String) -> Unit
) {
    val options = listOf(
        "ar" to "العربية",
        "en" to "English",
        "fr" to "Français"
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = title,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            color = colors.onSurface
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEach { (code, label) ->
                val isSelected = selectedLang == code
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isSelected) BlueAccent else colors.background)
                        .border(
                            BorderStroke(1.dp, if (isSelected) BlueLight else colors.outline),
                            RoundedCornerShape(10.dp)
                        )
                        .clickable { onSelectLang(code) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) Color.White else colors.onSurface
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(colors.background)
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Text(
                text = preview,
                fontSize = 11.5.sp,
                color = EmeraldLight,
                fontWeight = FontWeight.Medium,
                maxLines = 2
            )
        }
    }
}

@Composable
private fun SettingsMenuRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    colors: ColorScheme,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconTint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = colors.onSurface)
            Text(subtitle, fontSize = 11.5.sp, color = colors.onSurfaceVariant)
        }
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun SettingsSubPageHeader(
    title: String,
    onBack: () -> Unit,
    colors: ColorScheme
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.onBackground)
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = colors.onBackground)
    }
}

@Composable
private fun AccessToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    colors: ColorScheme,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(icon, contentDescription = null, tint = if (checked) BlueLight else colors.onSurfaceVariant)
            Column {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, color = colors.onSurface)
                Text(subtitle, fontSize = 11.sp, color = colors.onSurfaceVariant, lineHeight = 14.sp)
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() },
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = BlueAccent)
        )
    }
}

@Composable
private fun SchedulerStepperRow(
    label: String,
    valueText: String,
    canDecrement: Boolean,
    canIncrement: Boolean,
    colors: ColorScheme,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            fontSize = 12.5.sp,
            color = colors.onSurface,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.background)
                    .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(8.dp))
                    .clickable(enabled = canDecrement, onClick = onDecrement),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "−",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (canDecrement) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.4f)
                )
            }
            Text(
                valueText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = BlueLight,
                modifier = Modifier.widthIn(min = 42.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.background)
                    .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(8.dp))
                    .clickable(enabled = canIncrement, onClick = onIncrement),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "+",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (canIncrement) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.4f)
                )
            }
        }
    }
}

@Composable
private fun MealColorPickerRow(
    label: String,
    selectedId: String,
    colors: ColorScheme,
    onSelect: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = colors.onSurface)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TicketColorPresets.ALL.forEach { preset ->
                val isSelected = preset.id == selectedId
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(preset.gradStart, preset.gradEnd)))
                        .then(
                            if (isSelected) Modifier.border(2.5.dp, Color.White, CircleShape)
                            else Modifier.border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                        )
                        .clickable { onSelect(preset.id) },
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}
