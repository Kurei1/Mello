package com.mealbooker.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import com.mealbooker.app.Constants
import com.mealbooker.app.MainActivity
import com.mealbooker.app.NotificationActionActivity
import com.mealbooker.app.R
import com.mealbooker.app.actions.MealKind
import com.mealbooker.app.data.pref.SecurePreferences

object NotificationHelper {

    private const val COLOR_EMERALD = 0xFF10B981.toInt()
    private const val COLOR_EMERALD_BG = 0xFF064E3B.toInt()
    private const val COLOR_AMBER = 0xFFF59E0B.toInt()
    private const val COLOR_AMBER_BG = 0xFF451A03.toInt()
    private const val COLOR_SLATE = 0xFF64748B.toInt()
    private const val COLOR_SLATE_BG = 0xFF1E293B.toInt()

    const val CHANNEL_ID_APP_INFO = "mello_app_info"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val bookingChannel = NotificationChannel(
            Constants.CHANNEL_ID_BOOKING,
            "Meal Booking Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notifications when meal reservations are confirmed, changed, or mismatched"
        }
        nm.createNotificationChannel(bookingChannel)

        val appInfoChannel = NotificationChannel(
            CHANNEL_ID_APP_INFO,
            "App Info",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Announcements, tips, and app updates from Mello"
        }
        nm.createNotificationChannel(appInfoChannel)

        val silentChannel = NotificationChannel(
            Constants.CHANNEL_ID_SILENT_STATUS,
            "Waiting & Background Sync",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Silent status updates while waiting for internet connection"
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(silentChannel)
    }

    private fun defaultAppSoundUri(context: Context, typeKey: String, isAlarm: Boolean): Uri {
        val rawRes = if (isAlarm) {
            R.raw.alarm_default
        } else {
            when (typeKey) {
                "booking" -> R.raw.notif_booking
                "changed" -> R.raw.notif_changed
                "mismatch" -> R.raw.notif_mismatch
                "failure" -> R.raw.notif_failure
                else -> R.raw.notif_booking
            }
        }
        return Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/$rawRes")
    }

    /**
     * Resolves (and creates if needed) an Android NotificationChannel configured with the user's
     * chosen system notification/alarm sound (or bundled MealBooker default .wav) & vibration settings.
     */
    private fun resolveChannelId(
        context: Context,
        typeKey: String,
        channelTitle: String,
        soundUriStr: String,
        isAlarm: Boolean = false
    ): String {
        ensureChannels(context)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return Constants.CHANNEL_ID_BOOKING

        val prefs = SecurePreferences(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val soundEnabled = prefs.soundNotificationEnabled
        val vibrateEnabled = prefs.vibrateNotificationEnabled
        val soundTag = if (!soundEnabled) "muted" else if (soundUriStr.isBlank()) "appdef_v1" else soundUriStr.hashCode().toString()
        val vibTag = if (vibrateEnabled) "v1" else "v0"
        val channelId = "meal_${typeKey}_${soundTag}_${vibTag}"

        if (nm.getNotificationChannel(channelId) == null) {
            val soundUri: Uri? = if (!soundEnabled) {
                null
            } else if (soundUriStr.isNotBlank()) {
                Uri.parse(soundUriStr)
            } else {
                defaultAppSoundUri(context, typeKey, isAlarm)
            }

            val audioAttrs = AudioAttributes.Builder()
                .setUsage(if (isAlarm) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val ch = NotificationChannel(
                channelId,
                channelTitle,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                setSound(soundUri, audioAttrs)
                enableVibration(vibrateEnabled)
            }
            nm.createNotificationChannel(ch)
        }
        return channelId
    }

    private fun createBadgeBitmap(bgColor: Int, strokeColor: Int, glyph: String): Bitmap {
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val rect = RectF(4f, 4f, size - 4f, size - 4f)
        val radius = 32f

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
        canvas.drawRoundRect(rect, radius, radius, fillPaint)

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        canvas.drawRoundRect(rect, radius, radius, strokePaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 54f
            textAlign = Paint.Align.CENTER
        }
        val yPos = (canvas.height / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
        canvas.drawText(glyph, canvas.width / 2f, yPos, textPaint)
        return bmp
    }

    private fun mainActivityPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
        return PendingIntent.getActivity(
            context,
            100,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun showBookingResult(
        context: Context,
        success: Boolean,
        title: String,
        body: String,
        isChange: Boolean = false
    ) {
        val prefs = SecurePreferences(context)
        if (success && isChange && !prefs.notifyOnChanged) return
        if (success && !isChange && !prefs.notifyOnSuccess) return
        if (!success && !prefs.notifyOnFailure) return

        val typeKey = when {
            !success -> "failure"
            isChange -> "changed"
            else -> "booking"
        }
        val channelTitle = when {
            !success -> "Booking Failures"
            isChange -> "Reservation Changes"
            else -> "Booking Confirmed"
        }
        val soundUri = when {
            !success -> prefs.failureSoundUri
            isChange -> prefs.changedSoundUri
            else -> prefs.bookingSoundUri
        }
        val channelId = resolveChannelId(context, typeKey, channelTitle, soundUri)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val accent = if (success) COLOR_EMERALD else COLOR_AMBER
        val badgeBg = if (success) COLOR_EMERALD_BG else COLOR_AMBER_BG
        val glyph = when {
            !success -> "⚠️"
            isChange -> "🔄"
            else -> "🍽️"
        }

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notif_mealbooker)
            .setLargeIcon(createBadgeBitmap(badgeBg, accent, glyph))
            .setColor(accent)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(mainActivityPendingIntent(context))
            .setAutoCancel(true)

        if (!prefs.soundNotificationEnabled) {
            builder.setSilent(true)
        } else {
            val effectiveSound = if (soundUri.isNotBlank()) Uri.parse(soundUri) else defaultAppSoundUri(context, typeKey, false)
            if (effectiveSound != null) builder.setSound(effectiveSound)
        }

        nm.notify(Constants.NOTIFICATION_ID_STATUS, builder.build())
    }

    fun showWaitingForInternetSilent(context: Context, lang: String, customBody: String? = null) {
        val prefs = SecurePreferences(context)
        if (!prefs.notifyOnWaitingInternet) return
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val title = when (lang) {
            "fr" -> "En attente d'Internet"
            "en" -> "Waiting for internet"
            else -> "في انتظار الاتصال بالإنترنت"
        }
        val body = customBody ?: when (lang) {
            "fr" -> "La réservation reprendra automatiquement dès le retour de la connexion."
            "en" -> "Pending reservations will resume automatically once connected."
            else -> "سيتم استكمال الحجز تلقائياً فور توفر الاتصال بالإنترنت."
        }

        val bookIntent = Intent(context, NotificationActionActivity::class.java).apply {
            action = BookingScheduler.ACTION_BOOK_NOW
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val bookPending = PendingIntent.getActivity(
            context,
            3002,
            bookIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val actionLabel = when (lang) {
            "fr" -> "Réessayer"
            "en" -> "Retry Now"
            else -> "إعادة المحاولة"
        }

        val notif = NotificationCompat.Builder(context, Constants.CHANNEL_ID_SILENT_STATUS)
            .setSmallIcon(R.drawable.ic_notif_mealbooker)
            .setLargeIcon(createBadgeBitmap(COLOR_SLATE_BG, COLOR_SLATE, "⏳"))
            .setColor(COLOR_SLATE)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .addAction(0, actionLabel, bookPending)
            .setContentIntent(mainActivityPendingIntent(context))
            .setAutoCancel(true)
            .build()

        nm.notify(Constants.NOTIFICATION_ID_STATUS + 2, notif)
    }

    fun showBookNowReminder(
        context: Context,
        lang: String,
        isNetworkBack: Boolean,
        urgentSummary: String? = null,
        urgentDateIsos: List<String> = emptyList()
    ) {
        val prefs = SecurePreferences(context)
        val channelId = resolveChannelId(context, "booking", "Booking Confirmed", prefs.bookingSoundUri)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val bookIntent = Intent(context, NotificationActionActivity::class.java).apply {
            action = BookingScheduler.ACTION_BOOK_NOW
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val bookPending = PendingIntent.getActivity(
            context,
            3001,
            bookIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = Intent(context, BookingAlarmReceiver::class.java).apply {
            action = BookingScheduler.ACTION_DISMISS_REMINDER
            putStringArrayListExtra(BookingScheduler.EXTRA_URGENT_DATES, ArrayList(urgentDateIsos))
        }
        val dismissPending = PendingIntent.getBroadcast(
            context,
            3009,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when (lang) {
            "fr" -> if (isNetworkBack) "Connexion rétablie • Prêt à réserver" else "Rappel de réservation avant minuit"
            "en" -> if (isNetworkBack) "Internet Back • Ready to Book" else "Unbooked Meals • Before 12:00 AM"
            else -> if (isNetworkBack) "عاد الإنترنت • جاهز للحجز" else "وجبات غير محجوزة • قبل 12 ليلاً"
        }
        val body = if (!urgentSummary.isNullOrBlank()) {
            when (lang) {
                "fr" -> "À réserver avant minuit : $urgentSummary"
                "en" -> "Needs booking before 12:00 AM: $urgentSummary"
                else -> "تحتاج للحجز قبل منتصف الليل: $urgentSummary"
            }
        } else {
            when (lang) {
                "fr" -> if (isNetworkBack) "Appuyez sur Réserver pour terminer vos repas en attente."
                else "Vous avez des repas à réserver pour les prochains jours."
                "en" -> if (isNetworkBack) "Tap Book Now to complete your pending meal reservations."
                else "You have unbooked meals in your next 3-day window."
                else -> if (isNetworkBack) "اضغط احجز الآن لإكمال حجوزات الوجبات المعلقة."
                else "لديك وجبات غير محجوزة في الأيام القادمة."
            }
        }
        val actionLabel = when (lang) {
            "fr" -> "Réserver"
            "en" -> "Book Now"
            else -> "احجز الآن"
        }
        val dismissLabel = when (lang) {
            "fr" -> "Ignorer"
            "en" -> "Dismiss"
            else -> "تجاهل"
        }

        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notif_mealbooker)
            .setLargeIcon(createBadgeBitmap(COLOR_EMERALD_BG, COLOR_EMERALD, "🍽️"))
            .setColor(COLOR_EMERALD)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(0, actionLabel, bookPending)
            .addAction(0, dismissLabel, dismissPending)
            .setContentIntent(mainActivityPendingIntent(context))
            .setAutoCancel(true)
            .build()

        nm.notify(Constants.NOTIFICATION_ID_STATUS + 1, notif)
    }

    fun showPhoneLockedReminder(context: Context, lang: String) {
        val prefs = SecurePreferences(context)
        val channelId = resolveChannelId(context, "booking", "Booking Confirmed", prefs.bookingSoundUri)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val bookIntent = Intent(context, NotificationActionActivity::class.java).apply {
            action = BookingScheduler.ACTION_BOOK_NOW
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val bookPending = PendingIntent.getActivity(
            context,
            3002,
            bookIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when (lang) {
            "fr" -> "Téléphone verrouillé • Tâche reportée"
            "en" -> "Phone Was Locked • Task Snoozed"
            else -> "الهاتف مقفل • تم تأجيل المهمة"
        }
        val body = when (lang) {
            "fr" -> "Mello n'a pas pu réserver car votre téléphone était verrouillé. Appuyez sur Réserver pour lancer maintenant."
            "en" -> "Mello couldn't book because your phone was locked. It will retry later, or tap Book Now to run it now."
            else -> "تعذر الحجز لأن الهاتف كان مقفلاً. سيتم إعادة المحاولة لاحقاً، أو اضغط احجز الآن للتنفيذ فوراً."
        }
        val actionLabel = when (lang) {
            "fr" -> "Réserver"
            "en" -> "Book Now"
            else -> "احجز الآن"
        }

        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notif_mealbooker)
            .setLargeIcon(createBadgeBitmap(COLOR_AMBER_BG, COLOR_AMBER, "🔒"))
            .setColor(COLOR_AMBER)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(0, actionLabel, bookPending)
            .setContentIntent(mainActivityPendingIntent(context))
            .setAutoCancel(true)
            .build()

        nm.notify(Constants.NOTIFICATION_ID_STATUS + 4, notif)
    }

    fun showRestaurantMismatch(
        context: Context,
        lang: String,
        targetDate: String,
        ticketMealType: String,
        dateIso: String?,
        dayOfMonth: Int?,
        dayOfWeek: Int?,
        meal: MealKind,
        oldRestaurant: String,
        newRestaurant: String,
        notifId: Int
    ) {
        val prefs = SecurePreferences(context)
        if (!prefs.notifyOnMismatch) return
        val channelId = resolveChannelId(context, "mismatch", "Restaurant Mismatches", prefs.mismatchSoundUri)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val mealLabel = when (lang) {
            "fr" -> when (meal) {
                MealKind.BREAKFAST -> "Petit-déjeuner"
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

        val title = when (lang) {
            "fr" -> "Restaurant du $mealLabel modifié"
            "en" -> "$mealLabel restaurant changed"
            else -> "تم تغيير مطعم $mealLabel"
        }
        val body = when (lang) {
            "fr" -> "Changé de $oldRestaurant à $newRestaurant ($targetDate). Le restaurer ?"
            "en" -> "Changed from $oldRestaurant to $newRestaurant ($targetDate). Restore it back?"
            else -> "تم تغيير المطعم من $oldRestaurant إلى $newRestaurant ($targetDate). هل تريد استرجاع المطعم القديم؟"
        }
        val restoreLabel = when (lang) {
            "fr" -> "Oui, restaurer"
            "en" -> "Yes, Restore Old"
            else -> "نعم، استرجاع القديم"
        }
        val keepLabel = when (lang) {
            "fr" -> "Non, garder"
            "en" -> "No, Keep New"
            else -> "لا، إبقاء الجديد"
        }

        val restoreIntent = Intent(context, NotificationActionActivity::class.java).apply {
            action = MismatchActionReceiver.ACTION_RESTORE_OLD
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MismatchActionReceiver.EXTRA_NOTIF_ID, notifId)
            putExtra(MismatchActionReceiver.EXTRA_TARGET_DATE, targetDate)
            putExtra(MismatchActionReceiver.EXTRA_MEAL_TYPE, ticketMealType)
            putExtra(MismatchActionReceiver.EXTRA_DATE_ISO, dateIso ?: "")
            putExtra(MismatchActionReceiver.EXTRA_DAY_OF_MONTH, dayOfMonth ?: -1)
            putExtra(MismatchActionReceiver.EXTRA_DAY_OF_WEEK, dayOfWeek ?: -1)
            putExtra(MismatchActionReceiver.EXTRA_MEAL_CODE, meal.code)
            putExtra(MismatchActionReceiver.EXTRA_OLD_RESTAURANT, oldRestaurant)
            putExtra(MismatchActionReceiver.EXTRA_NEW_RESTAURANT, newRestaurant)
        }
        val restorePending = PendingIntent.getActivity(
            context,
            notifId * 10 + 1,
            restoreIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val keepIntent = Intent(context, MismatchActionReceiver::class.java).apply {
            action = MismatchActionReceiver.ACTION_KEEP_NEW
            putExtra(MismatchActionReceiver.EXTRA_NOTIF_ID, notifId)
            putExtra(MismatchActionReceiver.EXTRA_TARGET_DATE, targetDate)
            putExtra(MismatchActionReceiver.EXTRA_MEAL_TYPE, ticketMealType)
            putExtra(MismatchActionReceiver.EXTRA_NEW_RESTAURANT, newRestaurant)
        }
        val keepPending = PendingIntent.getBroadcast(
            context,
            notifId * 10 + 2,
            keepIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notif_mealbooker)
            .setLargeIcon(createBadgeBitmap(COLOR_AMBER_BG, COLOR_AMBER, "⚠️"))
            .setColor(COLOR_AMBER)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(mainActivityPendingIntent(context))
            .addAction(0, keepLabel, keepPending)
            .setAutoCancel(true)

        if (!prefs.soundNotificationEnabled) {
            builder.setSilent(true)
        } else {
            val effectiveSound = if (prefs.mismatchSoundUri.isNotBlank()) Uri.parse(prefs.mismatchSoundUri) else defaultAppSoundUri(context, "mismatch", false)
            if (effectiveSound != null) builder.setSound(effectiveSound)
        }

        if (!dateIso.isNullOrBlank() && dayOfMonth != null && dayOfMonth > 0 && dayOfWeek != null && dayOfWeek > 0) {
            builder.addAction(0, restoreLabel, restorePending)
        }

        nm.notify(notifId, builder.build())
    }

    fun showAppInfoNotification(
        context: Context,
        id: String,
        title: String,
        message: String,
        type: String
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val (accent, badgeBg, glyph) = when (type.lowercase(java.util.Locale.US)) {
            "welcome" -> Triple(0xFF3B82F6.toInt(), 0xFF172554.toInt(), "👋")
            "update" -> Triple(COLOR_EMERALD, COLOR_EMERALD_BG, "⬇️")
            "tip" -> Triple(COLOR_AMBER, COLOR_AMBER_BG, "💡")
            "warning" -> Triple(COLOR_AMBER, COLOR_AMBER_BG, "⚠️")
            "error", "alert" -> Triple(0xFFEF4444.toInt(), 0xFF450A0A.toInt(), "🚨")
            "success" -> Triple(COLOR_EMERALD, COLOR_EMERALD_BG, "✅")
            else -> Triple(0xFF3B82F6.toInt(), 0xFF172554.toInt(), "ℹ️")
        }

        val notif = NotificationCompat.Builder(context, CHANNEL_ID_APP_INFO)
            .setSmallIcon(R.drawable.ic_notif_mealbooker)
            .setLargeIcon(createBadgeBitmap(badgeBg, accent, glyph))
            .setColor(accent)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(mainActivityPendingIntent(context))
            .setAutoCancel(true)
            .build()

        val notifId = 4100 + (id.hashCode() and 0x0FFF)
        nm.notify(notifId, notif)
    }

    fun showPreBookingWarning(context: Context, lang: String, isDelayed: Boolean = false) {
        val prefs = SecurePreferences(context)
        val channelId = resolveChannelId(context, "booking", "Booking Confirmed", prefs.bookingSoundUri)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val startNowIntent = Intent(context, NotificationActionActivity::class.java).apply {
            action = BookingScheduler.ACTION_BOOK_NOW
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val startNowPending = PendingIntent.getActivity(
            context,
            3011,
            startNowIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val delayIntent = Intent(context, BookingAlarmReceiver::class.java).apply {
            action = BookingScheduler.ACTION_DELAY_BOOKING_5M
        }
        val delayPending = PendingIntent.getBroadcast(
            context,
            3012,
            delayIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when (lang) {
            "fr" -> if (isDelayed) "Reporté de 5 min • Réservation auto" else "Réservation auto dans 5 min"
            "en" -> if (isDelayed) "Delayed 5 min • Auto-Booking" else "Auto-Booking starts in 5 min"
            else -> if (isDelayed) "تم التأجيل 5 دقائق • الحجز التلقائي" else "سيبدأ الحجز التلقائي خلال 5 دقائق"
        }
        val body = when (lang) {
            "fr" -> "Mello ouvrira PROGRES et réservera vos repas dans 5 minutes."
            "en" -> "Mello will automatically open PROGRES and book your meals in 5 minutes."
            else -> "سيقوم ميلو بفتح بروقرس وحجز وجباتك تلقائياً خلال 5 دقائق."
        }
        val startNowLabel = when (lang) {
            "fr" -> "Démarrer"
            "en" -> "Start Now"
            else -> "ابدأ الآن"
        }
        val delayLabel = when (lang) {
            "fr" -> "+5 min"
            "en" -> "+5 min"
            else -> "+5 دقائق"
        }

        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notif_mealbooker)
            .setLargeIcon(createBadgeBitmap(COLOR_AMBER_BG, COLOR_AMBER, "⏱️"))
            .setColor(COLOR_AMBER)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(0, startNowLabel, startNowPending)
            .addAction(0, delayLabel, delayPending)
            .setContentIntent(mainActivityPendingIntent(context))
            .setAutoCancel(true)
            .build()

        nm.notify(Constants.NOTIFICATION_ID_STATUS + 5, notif)
    }

    fun showTomorrowMealsSummary(context: Context, lang: String, mealLines: List<String>) {
        if (mealLines.isEmpty()) return
        val prefs = SecurePreferences(context)
        if (!prefs.notifyTomorrowSummary) return

        val channelId = resolveChannelId(context, "booking", "Booking Confirmed", prefs.bookingSoundUri)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val title = when (lang) {
            "fr" -> "Vos repas réservés pour demain 🍽️"
            "en" -> "Tomorrow's Booked Meals 🍽️"
            else -> "وجباتك المحجوزة ليوم الغد 🍽️"
        }
        val footer = when (lang) {
            "fr" -> "Vous pouvez encore changer de restaurant avant minuit."
            "en" -> "Need to switch a restaurant? You can change it before 12:00 AM."
            else -> "هل تريد تغيير المطعم؟ يمكنك التعديل قبل منتصف الليل."
        }
        val body = mealLines.joinToString("\n") + "\n\n" + footer

        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notif_mealbooker)
            .setLargeIcon(createBadgeBitmap(COLOR_EMERALD_BG, COLOR_EMERALD, "🍽️"))
            .setColor(COLOR_EMERALD)
            .setContentTitle(title)
            .setContentText(mealLines.joinToString(" • "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(mainActivityPendingIntent(context))
            .setAutoCancel(true)
            .build()

        nm.notify(Constants.NOTIFICATION_ID_STATUS + 6, notif)
    }

    fun showWelcomeBackNotification(context: Context, lang: String, detailBody: String) {
        val prefs = SecurePreferences(context)
        val channelId = resolveChannelId(context, "booking", "Booking Confirmed", prefs.bookingSoundUri)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val title = when (lang) {
            "fr" -> "Bon retour ! Mello reprend du service"
            "en" -> "Welcome back! Mello is back on duty"
            else -> "أهلاً بعودتك! ميلو عاد للعمل"
        }

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notif_mealbooker)
            .setLargeIcon(createBadgeBitmap(COLOR_EMERALD_BG, COLOR_EMERALD, "☀️"))
            .setColor(COLOR_EMERALD)
            .setContentTitle(title)
            .setContentText(detailBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detailBody))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(mainActivityPendingIntent(context))
            .setAutoCancel(true)

        if (!prefs.soundNotificationEnabled) {
            builder.setSilent(true)
        } else {
            val soundUri = prefs.bookingSoundUri
            val effectiveSound = if (soundUri.isNotBlank()) Uri.parse(soundUri) else defaultAppSoundUri(context, "booking", false)
            if (effectiveSound != null) builder.setSound(effectiveSound)
        }

        nm.notify(Constants.NOTIFICATION_ID_STATUS + 7, builder.build())
    }
}
