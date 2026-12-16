package com.mealbooker.app.data.pref

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.mealbooker.app.data.log.MelloLogger
import java.security.KeyStore
import java.time.LocalDate
import java.util.Calendar

/**
 * Splits storage for maximum UI speed without sacrificing security:
 * - Login credentials (`studentId`, `password`) and Supabase feedback session tokens live in EncryptedSharedPreferences.
 * - All non-sensitive app settings live in plain SharedPreferences (in-memory RAM cache, 0 AES calls).
 * - Automatically migrates existing non-credential settings out of the encrypted file once.
 */
class SecurePreferences(context: Context) {
    companion object {
        private const val PLAIN_PREFS_NAME = "meal_booker_settings"
        private const val ENCRYPTED_PREFS_NAME = "meal_booker_secure_prefs"
        private const val LEGACY_FALLBACK_PREFS_NAME = "meal_booker_prefs_fallback"
        private const val KEY_MIGRATED_V1 = "migrated_non_creds_v1"
        private const val KEY_LEGACY_WIPED = "legacy_fallback_wiped_v1"
        private const val KEY_BREAK_UNTIL_DATE = "break_until_date_iso"

        private val _breakUntilDateFlow = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        private const val KEY_SUPA_ACCESS_TOKEN = "supa_access_token"
        private const val KEY_SUPA_REFRESH_TOKEN = "supa_refresh_token"
        private const val KEY_SUPA_USER_ID = "supa_user_id"
        private const val KEY_SUPA_TOKEN_EXPIRES_AT = "supa_token_expires_at"
        private val ENCRYPTED_ONLY_KEYS = setOf(
            "student_id",
            "password",
            KEY_SUPA_ACCESS_TOKEN,
            KEY_SUPA_REFRESH_TOKEN,
            KEY_SUPA_USER_ID,
            KEY_SUPA_TOKEN_EXPIRES_AT
        )

        @Volatile
        private var cachedPlainPrefs: SharedPreferences? = null

        @Volatile
        private var cachedEncryptedPrefs: SharedPreferences? = null

        private fun getPlainPrefs(context: Context): SharedPreferences {
            return cachedPlainPrefs ?: synchronized(this) {
                cachedPlainPrefs ?: context.applicationContext
                    .getSharedPreferences(PLAIN_PREFS_NAME, Context.MODE_PRIVATE)
                    .also { cachedPlainPrefs = it }
            }
        }

        private fun wipeLegacyFallbackPrefs(context: Context, plain: SharedPreferences) {
            if (plain.getBoolean(KEY_LEGACY_WIPED, false)) return
            synchronized(this) {
                if (plain.getBoolean(KEY_LEGACY_WIPED, false)) return
                runCatching {
                    val appCtx = context.applicationContext
                    appCtx.getSharedPreferences(LEGACY_FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .clear()
                        .commit()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        appCtx.deleteSharedPreferences(LEGACY_FALLBACK_PREFS_NAME)
                    }
                }
                plain.edit().putBoolean(KEY_LEGACY_WIPED, true).apply()
            }
        }

        private fun createEncryptedPrefs(appCtx: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(appCtx)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                appCtx,
                ENCRYPTED_PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }

        private fun resetCorruptedKeystoreAndPrefs(appCtx: Context) {
            runCatching {
                appCtx.getSharedPreferences(ENCRYPTED_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .clear()
                    .commit()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    appCtx.deleteSharedPreferences(ENCRYPTED_PREFS_NAME)
                }
            }
            runCatching {
                val ks = KeyStore.getInstance("AndroidKeyStore")
                ks.load(null)
                if (ks.containsAlias(MasterKey.DEFAULT_MASTER_KEY_ALIAS)) {
                    ks.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
                }
            }
        }

        private fun getEncryptedPrefs(context: Context): SharedPreferences? {
            cachedEncryptedPrefs?.let { return it }
            return synchronized(this) {
                cachedEncryptedPrefs?.let { return@synchronized it }
                val appCtx = context.applicationContext
                val created = try {
                    createEncryptedPrefs(appCtx)
                } catch (_: Exception) {
                    resetCorruptedKeystoreAndPrefs(appCtx)
                    try {
                        createEncryptedPrefs(appCtx)
                    } catch (e2: Exception) {
                        MelloLogger.e(
                            "Security",
                            "Android Keystore unavailable; refusing plaintext credential storage",
                            e2
                        )
                        null
                    }
                }
                if (created != null) {
                    cachedEncryptedPrefs = created
                }
                created
            }
        }

        private fun migrateNonCredentialsIfNeeded(context: Context, plain: SharedPreferences) {
            if (plain.getBoolean(KEY_MIGRATED_V1, false)) return
            synchronized(this) {
                if (plain.getBoolean(KEY_MIGRATED_V1, false)) return
                try {
                    val enc = getEncryptedPrefs(context) ?: return
                    val allEnc = enc.all
                    val plainEditor = plain.edit()
                    val encEditor = enc.edit()
                    for ((key, value) in allEnc) {
                        if (key in ENCRYPTED_ONLY_KEYS) continue
                        when (value) {
                            is String -> plainEditor.putString(key, value)
                            is Boolean -> plainEditor.putBoolean(key, value)
                            is Int -> plainEditor.putInt(key, value)
                            is Long -> plainEditor.putLong(key, value)
                            is Float -> plainEditor.putFloat(key, value)
                        }
                        encEditor.remove(key)
                    }
                    plainEditor.putBoolean(KEY_MIGRATED_V1, true).apply()
                    encEditor.apply()
                } catch (_: Exception) {
                    plain.edit().putBoolean(KEY_MIGRATED_V1, true).apply()
                }
            }
        }

        /**
         * Monotonically increasing week index aligned to Sunday 00:00 (start of Algerian academic week).
         * 1970-01-04 was Sunday (epochDay = 3) -> (3 + 4) / 7 = 1. Every Sunday increments by +1.
         */
        fun sundayWeekIndex(cal: Calendar = Calendar.getInstance()): Long {
            val localDate = LocalDate.of(
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH)
            )
            return (localDate.toEpochDay() + 4L) / 7L
        }

        /**
         * Returns the next upcoming bookable date strictly after [today] matching [dayOfWeek]
         * (1..7 days ahead). If [dayOfWeek] is today or already passed earlier in [today]'s week,
         * this lands in next week.
         */
        fun nextBookableDateForDayOfWeek(
            dayOfWeek: Int,
            today: Calendar = Calendar.getInstance()
        ): Calendar {
            val todayDow = today.get(Calendar.DAY_OF_WEEK)
            var delta = dayOfWeek - todayDow
            if (delta <= 0) delta += 7
            return (today.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, delta)
            }
        }

        fun nextBookableWeekIndex(
            dayOfWeek: Int,
            today: Calendar = Calendar.getInstance()
        ): Long = sundayWeekIndex(nextBookableDateForDayOfWeek(dayOfWeek, today))

        fun isAlternateActiveForWeek(
            config: AlternatingRestaurantConfig,
            cal: Calendar = Calendar.getInstance()
        ): Boolean {
            if (!config.enabled) return false
            val weekDiff = sundayWeekIndex(cal) - config.anchorWeekIndex
            return (weekDiff and 1L) != 0L
        }

        fun isAlternateActiveForNextBooking(
            config: AlternatingRestaurantConfig,
            dayOfWeek: Int,
            today: Calendar = Calendar.getInstance()
        ): Boolean {
            if (!config.enabled) return false
            val targetCal = nextBookableDateForDayOfWeek(dayOfWeek, today)
            return isAlternateActiveForWeek(config, targetCal)
        }

        fun addDaysIso(days: Int, today: Calendar = Calendar.getInstance()): String {
            val todayDate = LocalDate.of(
                today.get(Calendar.YEAR),
                today.get(Calendar.MONTH) + 1,
                today.get(Calendar.DAY_OF_MONTH)
            )
            return todayDate.plusDays(days.toLong()).toString()
        }

        fun isBreakActiveOnDate(
            breakUntilDateIso: String,
            today: Calendar = Calendar.getInstance()
        ): Boolean {
            if (breakUntilDateIso.isBlank()) return false
            val returnDate = runCatching { LocalDate.parse(breakUntilDateIso.trim()) }.getOrNull() ?: return false
            val todayDate = LocalDate.of(
                today.get(Calendar.YEAR),
                today.get(Calendar.MONTH) + 1,
                today.get(Calendar.DAY_OF_MONTH)
            )
            return todayDate.isBefore(returnDate)
        }

        fun daysUntilBreakEnds(
            breakUntilDateIso: String,
            today: Calendar = Calendar.getInstance()
        ): Int {
            if (breakUntilDateIso.isBlank()) return 0
            val returnDate = runCatching { LocalDate.parse(breakUntilDateIso.trim()) }.getOrNull() ?: return 0
            val todayDate = LocalDate.of(
                today.get(Calendar.YEAR),
                today.get(Calendar.MONTH) + 1,
                today.get(Calendar.DAY_OF_MONTH)
            )
            return java.time.temporal.ChronoUnit.DAYS.between(todayDate, returnDate).toInt().coerceAtLeast(0)
        }
    }

    private val appContext: Context = context.applicationContext
    private val plainPrefs: SharedPreferences = getPlainPrefs(appContext).also {
        wipeLegacyFallbackPrefs(appContext, it)
        migrateNonCredentialsIfNeeded(appContext, it)
    }

    // Lazily opened ONLY when studentId or password is read/written (null if Keystore unavailable)
    private val encryptedPrefs: SharedPreferences?
        get() = getEncryptedPrefs(appContext)

    val isSecureStorageAvailable: Boolean
        get() = encryptedPrefs != null

    data class StoredSupabaseSession(
        val accessToken: String = "",
        val refreshToken: String = "",
        val userId: String = "",
        val expiresAtMs: Long = 0L
    )

    fun readSupabaseSession(): StoredSupabaseSession {
        val enc = encryptedPrefs ?: return StoredSupabaseSession()
        return StoredSupabaseSession(
            accessToken = enc.getString(KEY_SUPA_ACCESS_TOKEN, "").orEmpty(),
            refreshToken = enc.getString(KEY_SUPA_REFRESH_TOKEN, "").orEmpty(),
            userId = enc.getString(KEY_SUPA_USER_ID, "").orEmpty(),
            expiresAtMs = enc.getLong(KEY_SUPA_TOKEN_EXPIRES_AT, 0L)
        )
    }

    fun saveSupabaseSession(
        accessToken: String,
        refreshToken: String,
        userId: String,
        expiresAtMs: Long
    ): Boolean {
        val enc = encryptedPrefs ?: return false
        return enc.edit()
            .putString(KEY_SUPA_ACCESS_TOKEN, accessToken)
            .putString(KEY_SUPA_REFRESH_TOKEN, refreshToken)
            .putString(KEY_SUPA_USER_ID, userId)
            .putLong(KEY_SUPA_TOKEN_EXPIRES_AT, expiresAtMs)
            .commit()
    }

    fun saveCredentials(newStudentId: String, newPassword: String): Boolean {
        val enc = encryptedPrefs ?: return false
        return try {
            enc.edit()
                .putString("student_id", newStudentId)
                .putString("password", newPassword)
                .commit()
        } catch (_: Exception) {
            false
        }
    }

    val hasSavedPassword: Boolean
        get() = !encryptedPrefs?.getString("password", "").isNullOrEmpty()

    fun saveStudentId(newStudentId: String): Boolean {
        val enc = encryptedPrefs ?: return false
        return try {
            enc.edit()
                .putString("student_id", newStudentId)
                .commit()
        } catch (_: Exception) {
            false
        }
    }

    // --- ENCRYPTED CREDENTIALS ONLY ---
    var studentId: String
        get() = encryptedPrefs?.getString("student_id", "") ?: ""
        set(value) {
            encryptedPrefs?.edit()?.putString("student_id", value)?.apply()
        }

    var password: String
        get() = encryptedPrefs?.getString("password", "") ?: ""
        set(value) {
            encryptedPrefs?.edit()?.putString("password", value)?.apply()
        }

    // --- PLAIN IN-MEMORY SETTINGS (0 AES CALLS) ---
    var defaultRestaurant: String
        get() = plainPrefs.getString("default_restaurant", "") ?: ""
        set(value) = plainPrefs.edit().putString("default_restaurant", value).apply()

    var isAutomationEnabled: Boolean
        get() = plainPrefs.getBoolean("is_automation_enabled", true)
        set(value) = plainPrefs.edit().putBoolean("is_automation_enabled", value).apply()

    var scheduleHour: Int
        get() = plainPrefs.getInt("schedule_hour", 0) // 00:05 AM default
        set(value) = plainPrefs.edit().putInt("schedule_hour", value).apply()

    var scheduleMinute: Int
        get() = plainPrefs.getInt("schedule_minute", 5)
        set(value) = plainPrefs.edit().putInt("schedule_minute", value).apply()

    var autoRunRequested: Boolean
        get() = plainPrefs.getBoolean("auto_run_requested", false)
        set(value) = plainPrefs.edit().putBoolean("auto_run_requested", value).apply()

    var autoLoginOnlyEnabled: Boolean
        get() = plainPrefs.getBoolean("auto_login_only_enabled", false)
        set(value) = plainPrefs.edit().putBoolean("auto_login_only_enabled", value).apply()

    var terminateAutoAssistant: Boolean
        get() = plainPrefs.getBoolean("terminate_auto_assistant", false)
        set(value) = plainPrefs.edit().putBoolean("terminate_auto_assistant", value).apply()

    var pendingTodoReason: String
        get() = plainPrefs.getString("pending_todo_reason", "") ?: ""
        set(value) = plainPrefs.edit().putString("pending_todo_reason", value).apply()

    var pendingTodoDate: String
        get() = plainPrefs.getString("pending_todo_date", "") ?: ""
        set(value) = plainPrefs.edit().putString("pending_todo_date", value).apply()

    var appLanguage: String
        get() = plainPrefs.getString("app_language", "system") ?: "system"
        set(value) = plainPrefs.edit().putString("app_language", value).apply()

    var appTheme: String
        get() = plainPrefs.getString("app_theme", "system") ?: "system"
        set(value) = plainPrefs.edit().putString("app_theme", value).apply()

    var notifyOnSuccess: Boolean
        get() = plainPrefs.getBoolean("notify_on_success", true)
        set(value) = plainPrefs.edit().putBoolean("notify_on_success", value).apply()

    var notifyOnFailure: Boolean
        get() = plainPrefs.getBoolean("notify_on_failure", true)
        set(value) = plainPrefs.edit().putBoolean("notify_on_failure", value).apply()

    var reminderBeforeBooking: Boolean
        get() = plainPrefs.getBoolean("reminder_before_booking", false)
        set(value) = plainPrefs.edit().putBoolean("reminder_before_booking", value).apply()

    var reminderMinutesBefore: Int
        get() = plainPrefs.getInt("reminder_minutes_before", 15)
        set(value) = plainPrefs.edit().putInt("reminder_minutes_before", value).apply()

    var snoozeDurationMinutes: Int
        get() = plainPrefs.getInt("snooze_duration_minutes", 30)
        set(value) = plainPrefs.edit().putInt("snooze_duration_minutes", value).apply()

    var enableUrgentAlarmEscalation: Boolean
        get() = plainPrefs.getBoolean("enable_urgent_alarm_escalation", true)
        set(value) = plainPrefs.edit().putBoolean("enable_urgent_alarm_escalation", value).apply()

    var alarmCutoffHours: Int
        get() = plainPrefs.getInt("alarm_cutoff_hours", 6)
        set(value) = plainPrefs.edit().putInt("alarm_cutoff_hours", value).apply()

    var soundNotificationEnabled: Boolean
        get() = plainPrefs.getBoolean("sound_notification_enabled", true)
        set(value) = plainPrefs.edit().putBoolean("sound_notification_enabled", value).apply()

    var vibrateNotificationEnabled: Boolean
        get() = plainPrefs.getBoolean("vibrate_notification_enabled", true)
        set(value) = plainPrefs.edit().putBoolean("vibrate_notification_enabled", value).apply()

    var autoRetryOnNetworkError: Boolean
        get() = plainPrefs.getBoolean("auto_retry_on_network_error", true)
        set(value) = plainPrefs.edit().putBoolean("auto_retry_on_network_error", value).apply()

    var maxRetryAttempts: Int
        get() = plainPrefs.getInt("max_retry_attempts", 3)
        set(value) = plainPrefs.edit().putInt("max_retry_attempts", value).apply()

    var reminderFrequency: String
        get() = plainPrefs.getString("reminder_frequency", "every_30m") ?: "every_30m"
        set(value) = plainPrefs.edit().putString("reminder_frequency", value).apply()

    var overrideDndAlarm: Boolean
        get() = plainPrefs.getBoolean("override_dnd_alarm", true)
        set(value) = plainPrefs.edit().putBoolean("override_dnd_alarm", value).apply()

    var notifyOnScheduleShift: Boolean
        get() = plainPrefs.getBoolean("notify_on_schedule_shift", true)
        set(value) = plainPrefs.edit().putBoolean("notify_on_schedule_shift", value).apply()

    var dailyMorningBriefing: Boolean
        get() = plainPrefs.getBoolean("daily_morning_briefing", true)
        set(value) = plainPrefs.edit().putBoolean("daily_morning_briefing", value).apply()

    var morningBriefingHour: Int
        get() = plainPrefs.getInt("morning_briefing_hour", 7)
        set(value) = plainPrefs.edit().putInt("morning_briefing_hour", value).apply()

    var notifyOnMaintenance: Boolean
        get() = plainPrefs.getBoolean("notify_on_maintenance", true)
        set(value) = plainPrefs.edit().putBoolean("notify_on_maintenance", value).apply()

    var detailedNotificationBody: Boolean
        get() = plainPrefs.getBoolean("detailed_notification_body", true)
        set(value) = plainPrefs.edit().putBoolean("detailed_notification_body", value).apply()

    var lastCredsAuthTimestamp: Long
        get() = plainPrefs.getLong("last_creds_auth_ts", 0L)
        set(value) = plainPrefs.edit().putLong("last_creds_auth_ts", value).apply()

    var breakfastColorId: String
        get() = plainPrefs.getString("ticket_color_breakfast", "amber") ?: "amber"
        set(value) = plainPrefs.edit().putString("ticket_color_breakfast", value).apply()

    var lunchColorId: String
        get() = plainPrefs.getString("ticket_color_lunch", "rose") ?: "rose"
        set(value) = plainPrefs.edit().putString("ticket_color_lunch", value).apply()

    var dinnerColorId: String
        get() = plainPrefs.getString("ticket_color_dinner", "indigo") ?: "indigo"
        set(value) = plainPrefs.edit().putString("ticket_color_dinner", value).apply()

    // Per-notification-type toggles & system sound URIs
    var notifyOnChanged: Boolean
        get() = plainPrefs.getBoolean("notify_on_changed", true)
        set(value) = plainPrefs.edit().putBoolean("notify_on_changed", value).apply()

    var notifyOnMismatch: Boolean
        get() = plainPrefs.getBoolean("notify_on_mismatch", true)
        set(value) = plainPrefs.edit().putBoolean("notify_on_mismatch", value).apply()

    var notifyOnWaitingInternet: Boolean
        get() = plainPrefs.getBoolean("notify_on_waiting_internet", true)
        set(value) = plainPrefs.edit().putBoolean("notify_on_waiting_internet", value).apply()

    var bookingSoundUri: String
        get() = plainPrefs.getString("sound_uri_booking", "") ?: ""
        set(value) = plainPrefs.edit().putString("sound_uri_booking", value).apply()

    var bookingSoundName: String
        get() = plainPrefs.getString("sound_name_booking", "") ?: ""
        set(value) = plainPrefs.edit().putString("sound_name_booking", value).apply()

    var changedSoundUri: String
        get() = plainPrefs.getString("sound_uri_changed", "") ?: ""
        set(value) = plainPrefs.edit().putString("sound_uri_changed", value).apply()

    var changedSoundName: String
        get() = plainPrefs.getString("sound_name_changed", "") ?: ""
        set(value) = plainPrefs.edit().putString("sound_name_changed", value).apply()

    var mismatchSoundUri: String
        get() = plainPrefs.getString("sound_uri_mismatch", "") ?: ""
        set(value) = plainPrefs.edit().putString("sound_uri_mismatch", value).apply()

    var mismatchSoundName: String
        get() = plainPrefs.getString("sound_name_mismatch", "") ?: ""
        set(value) = plainPrefs.edit().putString("sound_name_mismatch", value).apply()

    var failureSoundUri: String
        get() = plainPrefs.getString("sound_uri_failure", "") ?: ""
        set(value) = plainPrefs.edit().putString("sound_uri_failure", value).apply()

    var failureSoundName: String
        get() = plainPrefs.getString("sound_name_failure", "") ?: ""
        set(value) = plainPrefs.edit().putString("sound_name_failure", value).apply()

    var alarmSoundUri: String
        get() = plainPrefs.getString("sound_uri_alarm", "") ?: ""
        set(value) = plainPrefs.edit().putString("sound_uri_alarm", value).apply()

    var alarmSoundName: String
        get() = plainPrefs.getString("sound_name_alarm", "") ?: ""
        set(value) = plainPrefs.edit().putString("sound_name_alarm", value).apply()

    var alarmLoopEnabled: Boolean
        get() = plainPrefs.getBoolean("alarm_loop_enabled", true)
        set(value) = plainPrefs.edit().putBoolean("alarm_loop_enabled", value).apply()

    // --- PER-DAY SCHEDULER CONFIG & SMART CARRY-OVER ---
    data class DaySchedulerConfig(
        val dayOfWeek: Int, // Calendar.SUNDAY (1) .. Calendar.SATURDAY (7)
        val enabled: Boolean = false,
        val startHour: Int = 10,
        val startMinute: Int = 0,
        val retryCount: Int = 3,
        val retryGapMinutes: Int = 180,
        val alarmEnabled: Boolean = true,
        val alarmHour: Int = 21,
        val alarmMinute: Int = 0,
        val alarmSnoozeMinutes: Int = 10,
        val reminderEnabled: Boolean = true,
        val reminderHour: Int = 18,
        val reminderMinute: Int = 0,
        val reminderRepeatCount: Int = 3,
        val reminderIntervalMinutes: Int = 30
    )

    fun getDaySchedulerConfig(dayOfWeek: Int): DaySchedulerConfig {
        val raw = plainPrefs.getString("day_sched_config_$dayOfWeek", null) ?: return DaySchedulerConfig(
            dayOfWeek = dayOfWeek,
            enabled = false,
            startHour = scheduleHour,
            startMinute = scheduleMinute
        )
        val parts = raw.split("|")
        return if (parts.size >= 14) {
            DaySchedulerConfig(
                dayOfWeek = dayOfWeek,
                enabled = parts[0].toBooleanStrictOrNull() ?: false,
                startHour = (parts[1].toIntOrNull() ?: 10).coerceIn(0, 23),
                startMinute = (parts[2].toIntOrNull() ?: 0).coerceIn(0, 59),
                retryCount = (parts[3].toIntOrNull() ?: 3).coerceIn(0, 20),
                retryGapMinutes = (parts[4].toIntOrNull() ?: 180).coerceIn(5, 720),
                alarmEnabled = parts[5].toBooleanStrictOrNull() ?: true,
                alarmHour = (parts[6].toIntOrNull() ?: 21).coerceIn(0, 23),
                alarmMinute = (parts[7].toIntOrNull() ?: 0).coerceIn(0, 59),
                alarmSnoozeMinutes = (parts[8].toIntOrNull() ?: 10).coerceIn(5, 1435),
                reminderEnabled = parts[9].toBooleanStrictOrNull() ?: true,
                reminderHour = (parts[10].toIntOrNull() ?: 18).coerceIn(0, 23),
                reminderMinute = (parts[11].toIntOrNull() ?: 0).coerceIn(0, 59),
                reminderRepeatCount = (parts[12].toIntOrNull() ?: 3).coerceIn(0, 20),
                reminderIntervalMinutes = (parts[13].toIntOrNull() ?: 30).coerceIn(5, 360)
            )
        } else if (parts.size >= 9) {
            DaySchedulerConfig(
                dayOfWeek = dayOfWeek,
                enabled = parts[0].toBooleanStrictOrNull() ?: false,
                startHour = (parts[1].toIntOrNull() ?: 10).coerceIn(0, 23),
                startMinute = (parts[2].toIntOrNull() ?: 0).coerceIn(0, 59),
                retryCount = (parts[3].toIntOrNull() ?: 3).coerceIn(0, 20),
                retryGapMinutes = (parts[4].toIntOrNull() ?: 180).coerceIn(5, 720),
                alarmEnabled = parts[5].toBooleanStrictOrNull() ?: true,
                reminderEnabled = parts[6].toBooleanStrictOrNull() ?: true,
                reminderRepeatCount = (parts[7].toIntOrNull() ?: 3).coerceIn(0, 20),
                reminderIntervalMinutes = (parts[8].toIntOrNull() ?: 30).coerceIn(5, 360)
            )
        } else {
            DaySchedulerConfig(dayOfWeek = dayOfWeek)
        }
    }

    fun setDaySchedulerConfig(config: DaySchedulerConfig) {
        val serialized = listOf(
            config.enabled,
            config.startHour,
            config.startMinute,
            config.retryCount,
            config.retryGapMinutes,
            config.alarmEnabled,
            config.alarmHour,
            config.alarmMinute,
            config.alarmSnoozeMinutes,
            config.reminderEnabled,
            config.reminderHour,
            config.reminderMinute,
            config.reminderRepeatCount,
            config.reminderIntervalMinutes
        ).joinToString("|")
        plainPrefs.edit().putString("day_sched_config_${config.dayOfWeek}", serialized).apply()
    }

    fun getDayPresetSource(dayOfWeek: Int): String =
        plainPrefs.getString("day_sched_preset_$dayOfWeek", "default") ?: "default"

    fun setDayPresetSource(dayOfWeek: Int, source: String) {
        plainPrefs.edit().putString("day_sched_preset_$dayOfWeek", source).apply()
    }

    /**
     * Persists a day's own custom preset independently of its active config, so switching
     * back to Default (or temporarily disabling the day) NEVER loses that day's saved preset!
     */
    fun getDayCustomPreset(dayOfWeek: Int): DaySchedulerConfig? {
        val raw = plainPrefs.getString("day_sched_custom_preset_$dayOfWeek", null) ?: return null
        val parts = raw.split("|")
        if (parts.size < 14) return null
        return DaySchedulerConfig(
            dayOfWeek = dayOfWeek,
            enabled = true,
            startHour = (parts[1].toIntOrNull() ?: 10).coerceIn(0, 23),
            startMinute = (parts[2].toIntOrNull() ?: 0).coerceIn(0, 59),
            retryCount = (parts[3].toIntOrNull() ?: 3).coerceIn(0, 20),
            retryGapMinutes = (parts[4].toIntOrNull() ?: 180).coerceIn(5, 720),
            alarmEnabled = parts[5].toBooleanStrictOrNull() ?: true,
            alarmHour = (parts[6].toIntOrNull() ?: 21).coerceIn(0, 23),
            alarmMinute = (parts[7].toIntOrNull() ?: 0).coerceIn(0, 59),
            alarmSnoozeMinutes = (parts[8].toIntOrNull() ?: 10).coerceIn(5, 1435),
            reminderEnabled = parts[9].toBooleanStrictOrNull() ?: true,
            reminderHour = (parts[10].toIntOrNull() ?: 18).coerceIn(0, 23),
            reminderMinute = (parts[11].toIntOrNull() ?: 0).coerceIn(0, 59),
            reminderRepeatCount = (parts[12].toIntOrNull() ?: 3).coerceIn(0, 20),
            reminderIntervalMinutes = (parts[13].toIntOrNull() ?: 30).coerceIn(5, 360)
        )
    }

    fun saveDayCustomPreset(config: DaySchedulerConfig) {
        val serialized = listOf(
            true,
            config.startHour,
            config.startMinute,
            config.retryCount,
            config.retryGapMinutes,
            config.alarmEnabled,
            config.alarmHour,
            config.alarmMinute,
            config.alarmSnoozeMinutes,
            config.reminderEnabled,
            config.reminderHour,
            config.reminderMinute,
            config.reminderRepeatCount,
            config.reminderIntervalMinutes
        ).joinToString("|")
        plainPrefs.edit().putString("day_sched_custom_preset_${config.dayOfWeek}", serialized).apply()
    }

    var carryOverDateIso: String
        get() = plainPrefs.getString("sched_carry_over_date", "") ?: ""
        set(value) = plainPrefs.edit().putString("sched_carry_over_date", value).apply()

    var carryOverSourceDow: Int
        get() = plainPrefs.getInt("sched_carry_over_source_dow", 0)
        set(value) = plainPrefs.edit().putInt("sched_carry_over_source_dow", value).apply()

    var retryTrackingDateIso: String
        get() = plainPrefs.getString("sched_retry_track_date", "") ?: ""
        set(value) = plainPrefs.edit().putString("sched_retry_track_date", value).apply()

    var retryAttemptsUsedToday: Int
        get() = plainPrefs.getInt("sched_retry_attempts_used", 0)
        set(value) = plainPrefs.edit().putInt("sched_retry_attempts_used", value).apply()

    var reminderTrackingDateIso: String
        get() = plainPrefs.getString("sched_reminder_track_date", "") ?: ""
        set(value) = plainPrefs.edit().putString("sched_reminder_track_date", value).apply()

    var reminderRepeatsUsedToday: Int
        get() = plainPrefs.getInt("sched_reminder_repeats_used", 0)
        set(value) = plainPrefs.edit().putInt("sched_reminder_repeats_used", value).apply()

    fun clearCarryOver() {
        plainPrefs.edit()
            .remove("sched_carry_over_date")
            .remove("sched_carry_over_source_dow")
            .apply()
    }

    fun resetDailyRetryAndReminder() {
        plainPrefs.edit()
            .putInt("sched_retry_attempts_used", 0)
            .putInt("sched_reminder_repeats_used", 0)
            .apply()
    }

    var settledAlertDates: Set<String>
        get() = plainPrefs.getStringSet("settled_alert_dates", emptySet())?.toSet() ?: emptySet()
        set(value) = plainPrefs.edit().putStringSet("settled_alert_dates", value.toSet()).apply()

    var notifyTomorrowSummary: Boolean
        get() = plainPrefs.getBoolean("notify_tomorrow_summary", true)
        set(value) = plainPrefs.edit().putBoolean("notify_tomorrow_summary", value).apply()

    // --- EXTRACTED PROGRES DATA DISPLAY LANGUAGES (3x3: ar / en / fr per category) ---
    var progresLangRestaurants: String
        get() = plainPrefs.getString("progres_lang_restaurants", "ar") ?: "ar"
        set(value) {
            plainPrefs.edit().putString("progres_lang_restaurants", value).apply()
            ProgresDataFormatter.notifyChanged()
        }

    var progresLangMeals: String
        get() = plainPrefs.getString("progres_lang_meals", "ar") ?: "ar"
        set(value) {
            plainPrefs.edit().putString("progres_lang_meals", value).apply()
            ProgresDataFormatter.notifyChanged()
        }

    var progresLangDays: String
        get() = plainPrefs.getString("progres_lang_days", null) ?: appLanguage
        set(value) {
            plainPrefs.edit().putString("progres_lang_days", value).apply()
            ProgresDataFormatter.notifyChanged()
        }

    fun isCredentialsAuthValid(): Boolean {
        val last = lastCredsAuthTimestamp
        if (last <= 0L) return false
        return (System.currentTimeMillis() - last) < 3L * 60L * 60L * 1000L
    }

    // --- WEEKLY ALTERNATING RESTAURANT ("Swap next week with...") ---
    data class AlternatingRestaurantConfig(
        val enabled: Boolean = false,
        val alternateRestaurant: String = "",
        val anchorWeekIndex: Long = 0L
    )

    fun currentSundayWeekIndex(cal: Calendar = Calendar.getInstance()): Long =
        Companion.sundayWeekIndex(cal)

    fun nextBookableWeekIndex(dayOfWeek: Int, today: Calendar = Calendar.getInstance()): Long =
        Companion.nextBookableWeekIndex(dayOfWeek, today)

    fun getAlternatingRestaurant(dayOfWeek: Int, mealCode: String): AlternatingRestaurantConfig {
        val raw = plainPrefs.getString("alt_rest_${dayOfWeek}_${mealCode}", null)
            ?: return AlternatingRestaurantConfig()
        val parts = raw.split("|", limit = 3)
        if (parts.size < 3) return AlternatingRestaurantConfig()
        return AlternatingRestaurantConfig(
            enabled = parts[0].toBooleanStrictOrNull() ?: false,
            anchorWeekIndex = parts[1].toLongOrNull() ?: currentSundayWeekIndex(),
            alternateRestaurant = parts[2]
        )
    }

    fun setAlternatingRestaurant(
        dayOfWeek: Int,
        mealCode: String,
        config: AlternatingRestaurantConfig
    ) {
        val cleanAlt = config.alternateRestaurant.replace("|", " ").trim()
        val serialized = "${config.enabled}|${config.anchorWeekIndex}|$cleanAlt"
        plainPrefs.edit().putString("alt_rest_${dayOfWeek}_${mealCode}", serialized).apply()
    }

    /**
     * True when the alternate (2nd) restaurant is active for [cal]'s Sunday-aligned week.
     * Starts with primary (false) on [config.anchorWeekIndex], flips to alternate (true) next week, etc.
     */
    fun isAlternateActiveForWeek(
        config: AlternatingRestaurantConfig,
        cal: Calendar = Calendar.getInstance()
    ): Boolean = Companion.isAlternateActiveForWeek(config, cal)

    fun isAlternateActiveForNextBooking(
        config: AlternatingRestaurantConfig,
        dayOfWeek: Int,
        today: Calendar = Calendar.getInstance()
    ): Boolean = Companion.isAlternateActiveForNextBooking(config, dayOfWeek, today)

    /**
     * Resolves the effective restaurant for a specific target date [targetCal].
     * Falls back to [primaryRestaurant] if alternating is off or alternate restaurant is blank.
     */
    fun resolveRestaurantForDate(
        dayOfWeek: Int,
        mealCode: String,
        primaryRestaurant: String,
        targetCal: Calendar
    ): String {
        val alt = getAlternatingRestaurant(dayOfWeek, mealCode)
        if (alt.enabled && alt.alternateRestaurant.isNotBlank() && isAlternateActiveForWeek(alt, targetCal)) {
            return alt.alternateRestaurant
        }
        return primaryRestaurant
    }

    // --- TAKE A BREAK / HOLIDAY PAUSE ---
    var breakUntilDateIso: String
        get() = plainPrefs.getString(KEY_BREAK_UNTIL_DATE, "").orEmpty().also {
            if (_breakUntilDateFlow.value == null) _breakUntilDateFlow.value = it
        }
        set(value) {
            val trimmed = value.trim()
            plainPrefs.edit().putString(KEY_BREAK_UNTIL_DATE, trimmed).apply()
            _breakUntilDateFlow.value = trimmed
        }

    fun observeBreakUntilDateIso(): kotlinx.coroutines.flow.StateFlow<String?> {
        if (_breakUntilDateFlow.value == null) {
            _breakUntilDateFlow.value = breakUntilDateIso
        }
        return _breakUntilDateFlow
    }

    fun isOnBreak(today: Calendar = Calendar.getInstance()): Boolean =
        isBreakActiveOnDate(breakUntilDateIso, today)

    fun clearBreak() {
        breakUntilDateIso = ""
    }

    // --- MOST-USED RESTAURANT RANKING (GLOBAL ACROSS ALL PICKERS) ---
    fun recordRestaurantUsed(rawName: String) {
        val key = rawName.trim()
        if (key.isBlank()) return
        val json = runCatching {
            org.json.JSONObject(plainPrefs.getString("restaurant_usage_stats", "{}") ?: "{}")
        }.getOrElse { org.json.JSONObject() }
        val entry = json.optJSONObject(key) ?: org.json.JSONObject()
        entry.put("c", entry.optInt("c", 0) + 1)
        entry.put("t", System.currentTimeMillis())
        json.put(key, entry)
        plainPrefs.edit().putString("restaurant_usage_stats", json.toString()).apply()
    }

    fun sortRestaurantsByUsage(restaurants: List<String>): List<String> {
        if (restaurants.size <= 1) return restaurants
        val raw = plainPrefs.getString("restaurant_usage_stats", null) ?: return restaurants
        val json = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: return restaurants
        if (json.length() == 0) return restaurants
        return restaurants.withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<String>> { iv ->
                    json.optJSONObject(iv.value.trim())?.optInt("c", 0) ?: 0
                }.thenByDescending { iv ->
                    json.optJSONObject(iv.value.trim())?.optLong("t", 0L) ?: 0L
                }.thenBy { iv -> iv.index }
            )
            .map { it.value }
    }
}
