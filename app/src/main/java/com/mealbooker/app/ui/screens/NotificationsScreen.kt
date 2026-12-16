package com.mealbooker.app.ui.screens

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mealbooker.app.AppStrings
import com.mealbooker.app.Localization
import com.mealbooker.app.data.pref.SecurePreferences
import com.mealbooker.app.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { SecurePreferences(context) }
    val strings: AppStrings = remember(prefs.appLanguage) {
        Localization.getStrings(prefs.appLanguage)
    }

    var notifySuccess by remember { mutableStateOf(prefs.notifyOnSuccess) }
    var notifyChanged by remember { mutableStateOf(prefs.notifyOnChanged) }
    var notifyMismatch by remember { mutableStateOf(prefs.notifyOnMismatch) }
    var notifyWaiting by remember { mutableStateOf(prefs.notifyOnWaitingInternet) }
    var detailedBody by remember { mutableStateOf(prefs.detailedNotificationBody) }
    var notifyFailure by remember { mutableStateOf(prefs.notifyOnFailure) }
    var notifyMaintenance by remember { mutableStateOf(prefs.notifyOnMaintenance) }
    var notifyTomorrowSummary by remember { mutableStateOf(prefs.notifyTomorrowSummary) }

    val appDefaultSoundText = when (prefs.appLanguage) {
        "ar" -> "نغمة التطبيق الافتراضية"
        "fr" -> "Son par défaut Mello"
        else -> "Mello Default Sound"
    }
    val defaultSoundText = when (prefs.appLanguage) {
        "ar" -> "نغمة النظام الافتراضية"
        "fr" -> "Son système par défaut"
        else -> "System Default Sound"
    }
    var bookingSoundName by remember { mutableStateOf(prefs.bookingSoundName.ifBlank { appDefaultSoundText }) }
    var changedSoundName by remember { mutableStateOf(prefs.changedSoundName.ifBlank { appDefaultSoundText }) }
    var mismatchSoundName by remember { mutableStateOf(prefs.mismatchSoundName.ifBlank { appDefaultSoundText }) }
    var failureSoundName by remember { mutableStateOf(prefs.failureSoundName.ifBlank { appDefaultSoundText }) }
    var alarmSoundName by remember { mutableStateOf(prefs.alarmSoundName.ifBlank { defaultSoundText }) }
    var alarmLoopEnabled by remember { mutableStateOf(prefs.alarmLoopEnabled) }

    var pendingSoundTarget by remember { mutableStateOf("") }
    val ringtoneLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            val uriStr = uri?.toString().orEmpty()
            val title = if (uri != null) {
                RingtoneManager.getRingtone(context, uri)?.getTitle(context).orEmpty().ifBlank { defaultSoundText }
            } else {
                defaultSoundText
            }
            when (pendingSoundTarget) {
                "booking" -> {
                    prefs.bookingSoundUri = uriStr
                    prefs.bookingSoundName = title
                    bookingSoundName = title
                }
                "changed" -> {
                    prefs.changedSoundUri = uriStr
                    prefs.changedSoundName = title
                    changedSoundName = title
                }
                "mismatch" -> {
                    prefs.mismatchSoundUri = uriStr
                    prefs.mismatchSoundName = title
                    mismatchSoundName = title
                }
                "failure" -> {
                    prefs.failureSoundUri = uriStr
                    prefs.failureSoundName = title
                    failureSoundName = title
                }
                "alarm" -> {
                    prefs.alarmSoundUri = uriStr
                    prefs.alarmSoundName = title
                    alarmSoundName = title
                }
            }
        }
    }

    fun launchSystemSoundPicker(target: String, existingUriStr: String, ringtoneType: Int) {
        pendingSoundTarget = target
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, ringtoneType)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
            if (existingUriStr.isNotBlank()) {
                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(existingUriStr))
            }
        }
        ringtoneLauncher.launch(intent)
    }

    var reminderBefore by remember { mutableStateOf(prefs.reminderBeforeBooking) }
    var reminderMinutes by remember { mutableIntStateOf(prefs.reminderMinutesBefore) }
    var reminderFreq by remember { mutableStateOf(prefs.reminderFrequency) }
    var snoozeMinutes by remember { mutableIntStateOf(prefs.snoozeDurationMinutes) }

    var alarmEscalation by remember { mutableStateOf(prefs.enableUrgentAlarmEscalation) }
    var alarmHours by remember { mutableIntStateOf(prefs.alarmCutoffHours) }
    var overrideDnd by remember { mutableStateOf(prefs.overrideDndAlarm) }

    var scheduleShift by remember { mutableStateOf(prefs.notifyOnScheduleShift) }
    var dailySummary by remember { mutableStateOf(prefs.dailyMorningBriefing) }

    var soundEnabled by remember { mutableStateOf(prefs.soundNotificationEnabled) }
    var vibrateEnabled by remember { mutableStateOf(prefs.vibrateNotificationEnabled) }
    var autoRetry by remember { mutableStateOf(prefs.autoRetryOnNetworkError) }
    var maxRetries by remember { mutableIntStateOf(prefs.maxRetryAttempts) }

    var reminderMenuExpanded by remember { mutableStateOf(false) }
    var freqMenuExpanded by remember { mutableStateOf(false) }
    var snoozeMenuExpanded by remember { mutableStateOf(false) }
    var alarmMenuExpanded by remember { mutableStateOf(false) }
    var retryMenuExpanded by remember { mutableStateOf(false) }

    val colors = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Top Back Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = colors.onBackground
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                strings.notificationsPageTitle,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = colors.onBackground
            )
        }

        // Take a Break (Holiday Pause)
        com.mealbooker.app.ui.components.TakeABreakCard(
            prefs = prefs,
            langCode = prefs.appLanguage,
            colors = colors
        )

        // Section 1: Core Booking Notifications
        NotificationCardSection(
            title = when (prefs.appLanguage) {
                "ar" -> "تنبيهات حالة الحجز"
                "fr" -> "Alertes de réservation"
                else -> "Booking Status Alerts"
            },
            colors = colors
        ) {
            NotificationToggleRow(
                title = strings.notifySuccessTitle,
                desc = strings.notifySuccessDesc,
                checked = notifySuccess,
                colors = colors,
                onCheckedChange = {
                    notifySuccess = it
                    prefs.notifyOnSuccess = it
                }
            )

            if (notifySuccess) {
                SoundPickerRow(
                    label = when (prefs.appLanguage) {
                        "ar" -> "نغمة إشعار الحجز"
                        "fr" -> "Son de confirmation"
                        else -> "Booked Alert Sound"
                    },
                    soundName = bookingSoundName,
                    colors = colors,
                    onClick = { launchSystemSoundPicker("booking", prefs.bookingSoundUri, RingtoneManager.TYPE_NOTIFICATION) }
                )

                HorizontalDivider(color = colors.outline, thickness = 1.dp)

                NotificationToggleRow(
                    title = strings.detailedNotificationTitle,
                    desc = strings.detailedNotificationDesc,
                    checked = detailedBody,
                    colors = colors,
                    onCheckedChange = {
                        detailedBody = it
                        prefs.detailedNotificationBody = it
                    }
                )
            }

            HorizontalDivider(color = colors.outline, thickness = 1.dp)

            NotificationToggleRow(
                title = when (prefs.appLanguage) {
                    "ar" -> "إشعار تغيير المطعم"
                    "fr" -> "Notification de changement de restaurant"
                    else -> "Reservation Changed Alerts"
                },
                desc = when (prefs.appLanguage) {
                    "ar" -> "تنبيه عند تغيير مطعم الوجبة بنجاح"
                    "fr" -> "Alerte lorsque le restaurant est modifié"
                    else -> "Notify when a meal's restaurant is changed"
                },
                checked = notifyChanged,
                colors = colors,
                onCheckedChange = {
                    notifyChanged = it
                    prefs.notifyOnChanged = it
                }
            )
            if (notifyChanged) {
                SoundPickerRow(
                    label = when (prefs.appLanguage) {
                        "ar" -> "نغمة إشعار التغيير"
                        "fr" -> "Son de modification"
                        else -> "Changed Alert Sound"
                    },
                    soundName = changedSoundName,
                    colors = colors,
                    onClick = { launchSystemSoundPicker("changed", prefs.changedSoundUri, RingtoneManager.TYPE_NOTIFICATION) }
                )
            }

            HorizontalDivider(color = colors.outline, thickness = 1.dp)

            NotificationToggleRow(
                title = when (prefs.appLanguage) {
                    "ar" -> "تنبيه اختلاف التذكرة"
                    "fr" -> "Alerte de divergence"
                    else -> "Restaurant Mismatch Alerts"
                },
                desc = when (prefs.appLanguage) {
                    "ar" -> "سؤالك لاسترجاع المطعم القديم عند تغييره خارجياً"
                    "fr" -> "Demander de restaurer l'ancien restaurant"
                    else -> "Prompt to restore old restaurant when changed externally"
                },
                checked = notifyMismatch,
                colors = colors,
                onCheckedChange = {
                    notifyMismatch = it
                    prefs.notifyOnMismatch = it
                }
            )
            if (notifyMismatch) {
                SoundPickerRow(
                    label = when (prefs.appLanguage) {
                        "ar" -> "نغمة تنبيه الاختلاف"
                        "fr" -> "Son de divergence"
                        else -> "Mismatch Alert Sound"
                    },
                    soundName = mismatchSoundName,
                    colors = colors,
                    onClick = { launchSystemSoundPicker("mismatch", prefs.mismatchSoundUri, RingtoneManager.TYPE_NOTIFICATION) }
                )
            }

            HorizontalDivider(color = colors.outline, thickness = 1.dp)

            NotificationToggleRow(
                title = strings.notifyFailureTitle,
                desc = strings.notifyFailureDesc,
                checked = notifyFailure,
                colors = colors,
                onCheckedChange = {
                    notifyFailure = it
                    prefs.notifyOnFailure = it
                }
            )
            if (notifyFailure) {
                SoundPickerRow(
                    label = when (prefs.appLanguage) {
                        "ar" -> "نغمة تنبيه الفشل"
                        "fr" -> "Son d'échec"
                        else -> "Failure Alert Sound"
                    },
                    soundName = failureSoundName,
                    colors = colors,
                    onClick = { launchSystemSoundPicker("failure", prefs.failureSoundUri, RingtoneManager.TYPE_NOTIFICATION) }
                )
            }

            HorizontalDivider(color = colors.outline, thickness = 1.dp)

            NotificationToggleRow(
                title = when (prefs.appLanguage) {
                    "ar" -> "إشعار انتظار الإنترنت (صامت)"
                    "fr" -> "En attente d'Internet (silencieux)"
                    else -> "Waiting for Internet (Silent)"
                },
                desc = when (prefs.appLanguage) {
                    "ar" -> "إظهار تنبيه صامت عند انقطاع الإنترنت"
                    "fr" -> "Afficher une alerte silencieuse hors ligne"
                    else -> "Show silent status notification when offline"
                },
                checked = notifyWaiting,
                colors = colors,
                onCheckedChange = {
                    notifyWaiting = it
                    prefs.notifyOnWaitingInternet = it
                }
            )

            HorizontalDivider(color = colors.outline, thickness = 1.dp)

            NotificationToggleRow(
                title = strings.serverMaintenanceTitle,
                desc = strings.serverMaintenanceDesc,
                checked = notifyMaintenance,
                colors = colors,
                onCheckedChange = {
                    notifyMaintenance = it
                    prefs.notifyOnMaintenance = it
                }
            )

            HorizontalDivider(color = colors.outline, thickness = 1.dp)

            NotificationToggleRow(
                title = when (prefs.appLanguage) {
                    "ar" -> "ملخص وجبات الغد قبل منتصف الليل"
                    "fr" -> "Résumé des repas de demain"
                    else -> "Tomorrow's Meals Summary"
                },
                desc = when (prefs.appLanguage) {
                    "ar" -> "إشعار ذكي في آخر 6 ساعات قبل 12 ليلاً يذكّرك بالوجبات المحجوزة للغد ومطاعمها"
                    "fr" -> "Notification intelligente dans les 6h avant minuit listant vos repas et restaurants de demain"
                    else -> "Learner-timed notification in the last 6h before 12 AM showing tomorrow's booked meals & restaurants"
                },
                checked = notifyTomorrowSummary,
                colors = colors,
                onCheckedChange = {
                    notifyTomorrowSummary = it
                    prefs.notifyTomorrowSummary = it
                    com.mealbooker.app.service.BookingScheduler.scheduleDailyBooking(context)
                }
            )
        }

        // Section 2: Proactive Reminders & Snooze
        NotificationCardSection(
            title = when (prefs.appLanguage) {
                "ar" -> "التذكيرات الذكية والغفوة"
                "fr" -> "Rappels intelligents & report"
                else -> "Smart Reminders & Snooze"
            },
            colors = colors
        ) {
            NotificationToggleRow(
                title = strings.reminderTitle,
                desc = strings.reminderDesc,
                checked = reminderBefore,
                colors = colors,
                onCheckedChange = {
                    reminderBefore = it
                    prefs.reminderBeforeBooking = it
                }
            )

            if (reminderBefore) {
                HorizontalDivider(color = colors.outline, thickness = 1.dp)

                // Reminder Lead Time Dropdown
                NotificationDropdownRow(
                    label = strings.reminderTimeLabel,
                    selectedValue = "$reminderMinutes min",
                    expanded = reminderMenuExpanded,
                    onExpandChange = { reminderMenuExpanded = it },
                    colors = colors
                ) {
                    listOf(15, 30, 45, 60, 120).forEach { mins ->
                        DropdownMenuItem(
                            text = { Text("$mins min", color = colors.onSurface) },
                            onClick = {
                                reminderMinutes = mins
                                prefs.reminderMinutesBefore = mins
                                reminderMenuExpanded = false
                            }
                        )
                    }
                }

                HorizontalDivider(color = colors.outline, thickness = 1.dp)

                // Reminder Frequency Dropdown
                val freqLabel = when (reminderFreq) {
                    "hourly" -> when (prefs.appLanguage) {
                        "ar" -> "كل ساعة"
                        "fr" -> "Chaque heure"
                        else -> "Hourly"
                    }
                    "every_30m" -> when (prefs.appLanguage) {
                        "ar" -> "كل 30 دقيقة"
                        "fr" -> "Toutes les 30 min"
                        else -> "Every 30m"
                    }
                    else -> when (prefs.appLanguage) {
                        "ar" -> "مرة واحدة"
                        "fr" -> "Une fois"
                        else -> "Once"
                    }
                }
                NotificationDropdownRow(
                    label = strings.reminderFreqTitle,
                    selectedValue = freqLabel,
                    expanded = freqMenuExpanded,
                    onExpandChange = { freqMenuExpanded = it },
                    colors = colors
                ) {
                    listOf("once", "every_30m", "hourly").forEach { code ->
                        val itemText = when (code) {
                            "hourly" -> when (prefs.appLanguage) {
                                "ar" -> "كل ساعة حتى الحجز"
                                "fr" -> "Chaque heure jusqu'à réservation"
                                else -> "Hourly until booked"
                            }
                            "every_30m" -> when (prefs.appLanguage) {
                                "ar" -> "كل 30 دقيقة"
                                "fr" -> "Toutes les 30 min"
                                else -> "Every 30 min"
                            }
                            else -> when (prefs.appLanguage) {
                                "ar" -> "تنبيه لمرة واحدة"
                                "fr" -> "Alerte unique"
                                else -> "Single alert"
                            }
                        }
                        DropdownMenuItem(
                            text = { Text(itemText, color = colors.onSurface) },
                            onClick = {
                                reminderFreq = code
                                prefs.reminderFrequency = code
                                freqMenuExpanded = false
                            }
                        )
                    }
                }

                HorizontalDivider(color = colors.outline, thickness = 1.dp)

                // Snooze Duration Dropdown
                NotificationDropdownRow(
                    label = strings.snoozeLabel,
                    selectedValue = "$snoozeMinutes min",
                    expanded = snoozeMenuExpanded,
                    onExpandChange = { snoozeMenuExpanded = it },
                    colors = colors
                ) {
                    listOf(15, 30, 60, 120).forEach { mins ->
                        DropdownMenuItem(
                            text = { Text("$mins min", color = colors.onSurface) },
                            onClick = {
                                snoozeMinutes = mins
                                prefs.snoozeDurationMinutes = mins
                                snoozeMenuExpanded = false
                            }
                        )
                    }
                }
            }
        }

        // Section 3: Urgent Loud Alarm Escalation (When ≤ 6 hours remain)
        NotificationCardSection(
            title = when (prefs.appLanguage) {
                "ar" -> "المنبه الصوتي الطارئ"
                "fr" -> "Alarme sonore d'urgence"
                else -> "Critical Alarm Escalation"
            },
            colors = colors
        ) {
            NotificationToggleRow(
                title = strings.alarmEscalationTitle,
                desc = strings.alarmEscalationDesc,
                checked = alarmEscalation,
                colors = colors,
                onCheckedChange = {
                    alarmEscalation = it
                    prefs.enableUrgentAlarmEscalation = it
                }
            )

            if (alarmEscalation) {
                HorizontalDivider(color = colors.outline, thickness = 1.dp)

                NotificationDropdownRow(
                    label = strings.alarmCutoffLabel,
                    selectedValue = "$alarmHours hours",
                    expanded = alarmMenuExpanded,
                    onExpandChange = { alarmMenuExpanded = it },
                    colors = colors
                ) {
                    listOf(2, 4, 6, 8, 12).forEach { hrs ->
                        DropdownMenuItem(
                            text = { Text("$hrs hours", color = colors.onSurface) },
                            onClick = {
                                alarmHours = hrs
                                prefs.alarmCutoffHours = hrs
                                alarmMenuExpanded = false
                            }
                        )
                    }
                }

                HorizontalDivider(color = colors.outline, thickness = 1.dp)

                NotificationToggleRow(
                    title = strings.overrideDndTitle,
                    desc = strings.overrideDndDesc,
                    checked = overrideDnd,
                    colors = colors,
                    onCheckedChange = {
                        overrideDnd = it
                        prefs.overrideDndAlarm = it
                    }
                )

                HorizontalDivider(color = colors.outline, thickness = 1.dp)

                NotificationToggleRow(
                    title = when (prefs.appLanguage) {
                        "ar" -> "تكرار رنين المنبه"
                        "fr" -> "Répéter la sonnerie d'alarme"
                        else -> "Loop Alarm Ringtone"
                    },
                    desc = when (prefs.appLanguage) {
                        "ar" -> "استمرار صوت المنبه حتى يتم إيقافه"
                        "fr" -> "Continuer l'alarme jusqu'à l'arrêt"
                        else -> "Keep ringing alarm sound until dismissed"
                    },
                    checked = alarmLoopEnabled,
                    colors = colors,
                    onCheckedChange = {
                        alarmLoopEnabled = it
                        prefs.alarmLoopEnabled = it
                    }
                )

                HorizontalDivider(color = colors.outline, thickness = 1.dp)

                SoundPickerRow(
                    label = when (prefs.appLanguage) {
                        "ar" -> "نغمة المنبه من النظام"
                        "fr" -> "Sonnerie d'alarme système"
                        else -> "System Alarm Sound"
                    },
                    soundName = alarmSoundName,
                    colors = colors,
                    onClick = { launchSystemSoundPicker("alarm", prefs.alarmSoundUri.takeIf { it != "mello_default" } ?: "", RingtoneManager.TYPE_RINGTONE) }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isPhoneDefault = prefs.alarmSoundUri.isBlank()
                    val isMelloDefault = prefs.alarmSoundUri == "mello_default"
                    OutlinedButton(
                        onClick = {
                            prefs.alarmSoundUri = ""
                            prefs.alarmSoundName = defaultSoundText
                            alarmSoundName = defaultSoundText
                        },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (isPhoneDefault) BlueAccent else colors.outline),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (isPhoneDefault) BlueSubtle else colors.background,
                            contentColor = if (isPhoneDefault) BlueLight else colors.onSurfaceVariant
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            when (prefs.appLanguage) {
                                "ar" -> "نغمة الهاتف"
                                "fr" -> "Sonnerie téléphone"
                                else -> "Phone Default"
                            },
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            prefs.alarmSoundUri = "mello_default"
                            prefs.alarmSoundName = appDefaultSoundText
                            alarmSoundName = appDefaultSoundText
                        },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (isMelloDefault) BlueAccent else colors.outline),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (isMelloDefault) BlueSubtle else colors.background,
                            contentColor = if (isMelloDefault) BlueLight else colors.onSurfaceVariant
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            appDefaultSoundText,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                HorizontalDivider(color = colors.outline, thickness = 1.dp)

                Button(
                    onClick = {
                        context.startActivity(com.mealbooker.app.AlarmActivity.createIntent(context, isTest = true))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BluePrimary),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Alarm, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        when (prefs.appLanguage) {
                            "ar" -> "تجربة المنبه الآن"
                            "fr" -> "Tester l'alarme"
                            else -> "Test Alarm"
                        },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                }
            }
        }

        // Section 4: Schedule Shifts & Daily Briefing
        NotificationCardSection(
            title = when (prefs.appLanguage) {
                "ar" -> "الجدول والملخص اليومي"
                "fr" -> "Changements & résumé quotidien"
                else -> "Schedule Shifts & Daily Briefing"
            },
            colors = colors
        ) {
            NotificationToggleRow(
                title = strings.scheduleShiftTitle,
                desc = strings.scheduleShiftDesc,
                checked = scheduleShift,
                colors = colors,
                onCheckedChange = {
                    scheduleShift = it
                    prefs.notifyOnScheduleShift = it
                }
            )

            HorizontalDivider(color = colors.outline, thickness = 1.dp)

            NotificationToggleRow(
                title = strings.dailySummaryTitle,
                desc = strings.dailySummaryDesc,
                checked = dailySummary,
                colors = colors,
                onCheckedChange = {
                    dailySummary = it
                    prefs.dailyMorningBriefing = it
                }
            )
        }

        // Section 5: Alert Style & Network Resilience
        NotificationCardSection(
            title = when (prefs.appLanguage) {
                "ar" -> "نمط التنبيه ومقاومة الأخطاء"
                "fr" -> "Style d'alerte & résilience réseau"
                else -> "Alert Style & Network Resilience"
            },
            colors = colors
        ) {
            NotificationToggleRow(
                title = strings.soundAlertsTitle,
                desc = strings.soundAlertsDesc,
                checked = soundEnabled,
                colors = colors,
                onCheckedChange = {
                    soundEnabled = it
                    prefs.soundNotificationEnabled = it
                }
            )

            HorizontalDivider(color = colors.outline, thickness = 1.dp)

            NotificationToggleRow(
                title = strings.vibrateTitle,
                desc = when (prefs.appLanguage) {
                    "ar" -> "الاهتزاز عند صدور الإشعار"
                    "fr" -> "Retour haptique lors des alertes"
                    else -> "Haptic feedback on alerts"
                },
                checked = vibrateEnabled,
                colors = colors,
                onCheckedChange = {
                    vibrateEnabled = it
                    prefs.vibrateNotificationEnabled = it
                }
            )

            HorizontalDivider(color = colors.outline, thickness = 1.dp)

            NotificationToggleRow(
                title = strings.autoRetryTitle,
                desc = strings.autoRetryDesc,
                checked = autoRetry,
                colors = colors,
                onCheckedChange = {
                    autoRetry = it
                    prefs.autoRetryOnNetworkError = it
                }
            )

            if (autoRetry) {
                HorizontalDivider(color = colors.outline, thickness = 1.dp)

                NotificationDropdownRow(
                    label = strings.maxRetriesLabel,
                    selectedValue = "$maxRetries attempts",
                    expanded = retryMenuExpanded,
                    onExpandChange = { retryMenuExpanded = it },
                    colors = colors
                ) {
                    listOf(1, 2, 3, 5).forEach { count ->
                        DropdownMenuItem(
                            text = { Text("$count attempts", color = colors.onSurface) },
                            onClick = {
                                maxRetries = count
                                prefs.maxRetryAttempts = count
                                retryMenuExpanded = false
                            }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
    }
}

@Composable
fun NotificationCardSection(
    title: String,
    colors: ColorScheme,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = BlueLight,
            letterSpacing = 0.5.sp
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surface)
                .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(14.dp))
                .padding(14.dp)
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

@Composable
fun NotificationToggleRow(
    title: String,
    desc: String,
    checked: Boolean,
    colors: ColorScheme,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                desc,
                fontSize = 11.sp,
                color = colors.onSurfaceVariant,
                lineHeight = 15.sp
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = BlueAccent
            )
        )
    }
}

@Composable
fun NotificationDropdownRow(
    label: String,
    selectedValue: String,
    expanded: Boolean,
    onExpandChange: (Boolean) -> Unit,
    colors: ColorScheme,
    menuContent: @Composable ColumnScope.() -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            fontSize = 12.sp,
            color = colors.onSurfaceVariant,
            fontWeight = FontWeight.Medium
        )

        Box {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.background)
                    .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(8.dp))
                .clickable { onExpandChange(true) }
                .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    selectedValue,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = BlueLight
                )
                Icon(
                    imageVector = Icons.Default.ArrowDropDown,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { onExpandChange(false) },
                modifier = Modifier.background(colors.surface),
                content = menuContent
            )
        }
    }
}

@Composable
private fun SoundPickerRow(
    label: String,
    soundName: String,
    colors: ColorScheme,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.background)
            .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Default.MusicNote, contentDescription = null, tint = BlueLight, modifier = Modifier.size(16.dp))
            Column {
                Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                Text(soundName, fontSize = 11.sp, color = BlueLight)
            }
        }
        Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = colors.onSurfaceVariant)
    }
}
