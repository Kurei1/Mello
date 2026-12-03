package com.mealbooker.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.app.NotificationCompat
import com.mealbooker.app.Constants
import com.mealbooker.app.MainActivity
import com.mealbooker.app.actions.BookingBatch
import com.mealbooker.app.actions.BookingPlanner
import com.mealbooker.app.actions.MealKind
import com.mealbooker.app.data.db.AppDatabase
import com.mealbooker.app.data.log.MelloLogger
import com.mealbooker.app.data.model.BookingLog
import com.mealbooker.app.data.model.DaySchedule
import com.mealbooker.app.data.pref.SecurePreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class ProgresScreen {
    NOT_IN_PROGRES,
    APP_LOCKED,
    LOGIN,
    TWO_FA_CODE,
    TWO_FA,
    PORTAL_HOME,
    SERVICES_MENU,
    BOOKING_PAGE,
    MY_BOOKINGS,
    OTHER_TAB,
    LOADING,
    UNKNOWN
}

private enum class SessionPhase {
    NAVIGATING_TO_BOOKING,
    INITIAL_RESERVATION_CHECK,
    EXECUTING_BATCHES,
    FINAL_VERIFICATION,
    DRY_RUN_TEST
}

class ProgresAccessibilityService : AccessibilityService() {

    companion object {
        var instance: ProgresAccessibilityService? = null
            private set
    }

    private val TAG = "MealBookerService"
    private lateinit var prefs: SecurePreferences
    private lateinit var calibration: CalibrationStore
    private lateinit var database: AppDatabase
    private var workerHud: WorkerHudOverlay? = null
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.IO)

    private fun hudMsg(ar: String, en: String, fr: String): String = when (prefs.appLanguage) {
        "fr" -> fr
        "en" -> en
        else -> ar
    }

    private fun showHud(ar: String, en: String, fr: String) {
        if (CalibrationOverlayService.isRecordingActive || isAutoLoginOnlyMode) return
        if (workerHud == null) {
            workerHud = WorkerHudOverlay(applicationContext) {
                pauseAndContinueLater()
            }
        }
        val continueLabel = hudMsg("إكمال الحجز لاحقاً", "Continue Later", "Continuer plus tard")
        workerHud?.updateStatus(hudMsg(ar, en, fr), continueLabel)
    }

    private fun hideHud() {
        workerHud?.hide()
    }

    /**
     * Stops every active automation task/callback immediately while keeping the notifier
     * (Book Now reminder + pre-midnight retry scheduler) active so the user can resume later.
     */
    fun hasActiveBookingSession(): Boolean =
        activeSessionToken != null && !isAutoLoginOnlyMode

    fun pauseAndContinueLater() {
        val wasManual = isManualTriggerMode
        stepGeneration++
        handler.removeCallbacksAndMessages(null)
        AutomationDispatcher.cancelAll()
        clearTwoFaCodeWait()
        activeSessionToken = null
        isExecutingBookingLoop = false
        isAutoLoginOnlyMode = false
        isDryRunTestMode = false
        isManualTriggerMode = false
        sessionPhase = SessionPhase.NAVIGATING_TO_BOOKING
        currentBatchIndex = 0
        queuedMismatches.clear()
        restoreDnd()
        hideHud()

        BookingPlanner.savePendingTodo(applicationContext, "paused_by_user")
        BookingScheduler.scheduleRetryBeforeMidnight(applicationContext)
        NotificationHelper.showBookNowReminder(applicationContext, prefs.appLanguage, isNetworkBack = false)

        if (wasManual) {
            val returnIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
            }
            try {
                startActivity(returnIntent)
            } catch (_: Exception) {}
        } else {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    private var lastActionTime = 0L
    private var lastAutoLoginTime = 0L
    private var lastBiometricDismissTime = 0L
    private val ACTION_COOLDOWN = 900L
    private val BOOKING_STEP_DELAY = 2000L
    private val INACTIVITY_STALL_TIMEOUT_MS = 95_000L
    private val MAX_APP_RELAUNCH_RECOVERIES = 4
    private val MAX_BOOKING_PAGE_REOPEN_ATTEMPTS = 3
    private val TWO_FA_WAIT_DURATION_MS = 120_000L
    private val TWO_FA_GRACE_DURATION_MS = 10_000L

    // Active session state + Self-healing phase tracker
    private var activeSessionToken: BookingToken? = null
    private var isAutoLoginOnlyMode = false
    private var isDryRunTestMode = false
    private var isManualTriggerMode = false
    private var isExecutingBookingLoop = false
    private var isWaitingForTwoFaCode = false
    private var isTwoFaGracePeriod = false
    private var twoFaWaitDeadlineMs = 0L
    private var twoFaLeftScreenTicks = 0
    private var sessionPhase: SessionPhase = SessionPhase.NAVIGATING_TO_BOOKING
    private var currentBatchIndex: Int = 0
    private var stepGeneration: Int = 0
    private var lastProgressTime: Long = 0L
    private var lastRelaunchTime: Long = 0L
    private var appRelaunchRecoveriesUsed: Int = 0
    private var bookingPageReopenAttempts: Int = 0
    private var outsideProgresTicks: Int = 0
    private var twoFaSkipAttempts: Int = 0
    private var hasSeenProgresInCurrentLaunch: Boolean = false

    private var lastBookedPlan: List<BookingBatch> = emptyList()
    private var initialBookedPlan: List<BookingBatch> = emptyList()
    private var previousMirroredTickets: List<BookingLog> = emptyList()
    private val queuedMismatches = linkedMapOf<String, () -> Unit>()
    private var previousInterruptionFilter: Int? = null
    private var reconcileRetriesLeft = 2
    private var pageRefreshRetriesLeft = 3

    private fun markProgress() {
        lastProgressTime = System.currentTimeMillis()
    }

    private fun clearTwoFaCodeWait() {
        isWaitingForTwoFaCode = false
        isTwoFaGracePeriod = false
        twoFaWaitDeadlineMs = 0L
        twoFaLeftScreenTicks = 0
        workerHud?.hideActionButton()
    }

    private fun formatCountdownMmSs(remainingMs: Long): String {
        val totalSec = ((remainingMs.coerceAtLeast(0L) + 999L) / 1000L).toInt()
        val mins = totalSec / 60
        val secs = totalSec % 60
        return String.format(Locale.US, "%02d:%02d", mins, secs)
    }

    private fun startTwoFaCodeWait(isExtension: Boolean = false) {
        isWaitingForTwoFaCode = true
        isTwoFaGracePeriod = false
        twoFaLeftScreenTicks = 0
        twoFaWaitDeadlineMs = System.currentTimeMillis() + TWO_FA_WAIT_DURATION_MS
        markProgress()
        workerHud?.setContinueButtonVisible(true)
        workerHud?.hideActionButton()

        val fmt = formatCountdownMmSs(TWO_FA_WAIT_DURATION_MS)
        showHud(
            "أدخل رمز التحقق بخطوتين ($fmt)",
            "Enter your 2FA code ($fmt)",
            "Saisissez votre code 2FA ($fmt)"
        )
        MelloLogger.i("Booking", if (isExtension) "Extended 2FA code wait by 2 minutes" else "Detected 2FA verification code screen — pausing 2 minutes for user input")

        if (!isExtension) {
            val title = hudMsg(
                "مطلوب رمز التحقق (2FA)",
                "2FA Verification Required",
                "Code 2FA requis"
            )
            val body = hudMsg(
                "أدخل رمز التحقق بخطوتين داخل تطبيق بروقرس خلال دقيقتين ليستكمل ميلو الحجز تلقائياً.",
                "Enter your 2FA code in PROGRES within 2 minutes so Mello can resume booking automatically.",
                "Saisissez votre code 2FA dans PROGRES sous 2 minutes pour que Mello reprenne la réservation."
            )
            showNotification(title, body)
        }
    }

    /**
     * Schedules a delayed step bound to the current [stepGeneration].
     * If the user taps Continue Later, or the session finishes, or PROGRES closes and triggers
     * self-healing relaunch ([stepGeneration] increments), stale callbacks are automatically dropped!
     */
    private fun postStep(delayMs: Long, block: () -> Unit) {
        val expectedGen = stepGeneration
        handler.postDelayed({
            if (activeSessionToken != null && stepGeneration == expectedGen) {
                markProgress()
                block()
            }
        }, delayMs)
    }

    fun dismissNotificationShadeIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            } catch (_: Exception) {}
        }
    }

    private fun adoptPendingTokenIfPresent(): Boolean {
        val token = AutomationDispatcher.consumeToken() ?: return false
        stepGeneration++
        clearTwoFaCodeWait()
        activeSessionToken = token
        isAutoLoginOnlyMode = token.isAutoLoginOnly
        isDryRunTestMode = token.isDryRunTest
        isManualTriggerMode = token.isManualTrigger
        isExecutingBookingLoop = false
        sessionPhase = if (token.isDryRunTest) SessionPhase.DRY_RUN_TEST else SessionPhase.NAVIGATING_TO_BOOKING
        currentBatchIndex = 0
        appRelaunchRecoveriesUsed = 0
        bookingPageReopenAttempts = 0
        outsideProgresTicks = 0
        twoFaSkipAttempts = 0
        hasSeenProgresInCurrentLaunch = false
        val now = System.currentTimeMillis()
        lastProgressTime = now
        lastRelaunchTime = now
        Log.d(TAG, "Adopted token ${token.id}: autoLogin=$isAutoLoginOnlyMode, dryRun=$isDryRunTestMode, manual=$isManualTriggerMode")
        return true
    }

    /**
     * Self-healing recovery when PROGRES is closed, backgrounded, or crashes mid-session.
     * Unless the user explicitly tapped "Continue Later", Mello NEVER immediately marks the run
     * failed — it reopens PROGRES and resumes from the exact [sessionPhase] & [currentBatchIndex].
     */
    private fun recoverAndResumeProgres(reason: String) {
        if (activeSessionToken == null || isAutoLoginOnlyMode) return
        val now = System.currentTimeMillis()
        if (now - lastRelaunchTime < 3800L) return

        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km?.isKeyguardLocked == true) {
            Log.w(TAG, "Phone became locked during active session ($reason); snoozing cleanly")
            stepGeneration++
            activeSessionToken = null
            isExecutingBookingLoop = false
            restoreDnd()
            hideHud()
            BookingPlanner.savePendingTodo(applicationContext, "phone_locked_mid_run")
            BookingScheduler.scheduleRetryAfterGap(applicationContext)
            NotificationHelper.showPhoneLockedReminder(applicationContext, prefs.appLanguage)
            return
        }

        // Smarter Recovery: if PROGRES is still open in the Restaurant/Booking area, close & reopen
        // ONLY the restaurant page up to 3 times instead of killing & relaunching the entire app!
        val curScreen = if (isProgresInForeground()) detectCurrentScreen() else ProgresScreen.NOT_IN_PROGRES
        val isInRestaurantArea = curScreen == ProgresScreen.BOOKING_PAGE ||
            curScreen == ProgresScreen.MY_BOOKINGS ||
            curScreen == ProgresScreen.SERVICES_MENU
        if (isInRestaurantArea && bookingPageReopenAttempts < MAX_BOOKING_PAGE_REOPEN_ATTEMPTS) {
            bookingPageReopenAttempts++
            stepGeneration++
            isExecutingBookingLoop = true
            outsideProgresTicks = 0
            lastRelaunchTime = now
            markProgress()
            Log.w(TAG, "In-page recovery #$bookingPageReopenAttempts/$MAX_BOOKING_PAGE_REOPEN_ATTEMPTS ($reason) on $curScreen — reopening restaurant page only")
            showHud(
                "إعادة فتح صفحة الإطعام فقط (${bookingPageReopenAttempts}/$MAX_BOOKING_PAGE_REOPEN_ATTEMPTS)...",
                "Reopening restaurant page only (${bookingPageReopenAttempts}/$MAX_BOOKING_PAGE_REOPEN_ATTEMPTS)...",
                "Réouverture de la page repas (${bookingPageReopenAttempts}/$MAX_BOOKING_PAGE_REOPEN_ATTEMPTS)..."
            )
            refreshBookingPage { refreshed ->
                if (refreshed) {
                    resumeOrStartOnBookingPage()
                } else {
                    isExecutingBookingLoop = false
                    markProgress()
                }
            }
            return
        }

        if (appRelaunchRecoveriesUsed >= MAX_APP_RELAUNCH_RECOVERIES) {
            Log.e(TAG, "Exhausted $MAX_APP_RELAUNCH_RECOVERIES PROGRES relaunch recoveries ($reason)")
        com.mealbooker.app.data.log.MelloLogger.e("Progres", "Exhausted $MAX_APP_RELAUNCH_RECOVERIES PROGRES relaunch recoveries ($reason)")
            BookingPlanner.savePendingTodo(applicationContext, "progres_closed_repeatedly")
            BookingScheduler.scheduleRetryAfterGap(applicationContext)
            val msg = hudMsg(
                "تعذر إبقاء تطبيق بروقرس مفتوحاً بعد عدة محاولات. ستتم إعادة المحاولة لاحقاً.",
                "PROGRES closed repeatedly after $MAX_APP_RELAUNCH_RECOVERIES relaunches. Scheduled retry.",
                "PROGRES s'est fermé à plusieurs reprises. Nouvelle tentative planifiée."
            )
            finishSession(false, msg)
            return
        }

        appRelaunchRecoveriesUsed++
        stepGeneration++ // Cancel all stale delayed callbacks from before the close!
        isExecutingBookingLoop = false
        outsideProgresTicks = 0
        hasSeenProgresInCurrentLaunch = false
        lastRelaunchTime = now
        markProgress()

        Log.w(TAG, "Self-healing relaunch #$appRelaunchRecoveriesUsed ($reason), phase=$sessionPhase, batchIdx=$currentBatchIndex")
        dismissNotificationShadeIfNeeded()

        if (appRelaunchRecoveriesUsed >= 2 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            // Recovery #2+: clear PROGRES from Recents first so a frozen/unresponsive app UI state is reset cleanly!
            showHud(
                "تنظيف بروقرس من التطبيقات الأخيرة وإعادة فتحه (${appRelaunchRecoveriesUsed}/$MAX_APP_RELAUNCH_RECOVERIES)...",
                "Clearing PROGRES from Recents & reopening fresh (${appRelaunchRecoveriesUsed}/$MAX_APP_RELAUNCH_RECOVERIES)...",
                "Nettoyage de PROGRES des récents et relance (${appRelaunchRecoveriesUsed}/$MAX_APP_RELAUNCH_RECOVERIES)..."
            )
            clearProgresFromRecentsAndRelaunch()
        } else {
            showHud(
                "تم إغلاق بروقرس — جاري إعادة فتحه واستكمال الحجز (${appRelaunchRecoveriesUsed}/$MAX_APP_RELAUNCH_RECOVERIES)...",
                "PROGRES closed — reopening & resuming (${appRelaunchRecoveriesUsed}/$MAX_APP_RELAUNCH_RECOVERIES)...",
                "PROGRES fermé — réouverture et reprise (${appRelaunchRecoveriesUsed}/$MAX_APP_RELAUNCH_RECOVERIES)..."
            )
            handler.postDelayed({
                if (activeSessionToken != null) {
                    BookingScheduler.launchProgres(applicationContext)
                }
            }, 600L)
        }
    }

    /**
     * Opens Android Recents, swipes the centered app card upward to kill any stale PROGRES instance,
     * then launches a brand-new PROGRES session.
     */
    private fun clearProgresFromRecentsAndRelaunch() {
        performGlobalAction(GLOBAL_ACTION_RECENTS)
        handler.postDelayed({
            if (activeSessionToken == null) return@postDelayed
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val metrics = resources.displayMetrics
                val cx = metrics.widthPixels * 0.5f
                val path = Path().apply {
                    moveTo(cx, metrics.heightPixels * 0.58f)
                    lineTo(cx, metrics.heightPixels * 0.14f)
                }
                val swipe = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0L, 260L))
                    .build()
                dispatchGesture(swipe, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        handler.postDelayed({
                            if (activeSessionToken != null) {
                                lastRelaunchTime = System.currentTimeMillis()
                                BookingScheduler.launchProgres(applicationContext)
                            }
                        }, 650L)
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (activeSessionToken != null) {
                            lastRelaunchTime = System.currentTimeMillis()
                            BookingScheduler.launchProgres(applicationContext)
                        }
                    }
                }, null)
            } else {
                lastRelaunchTime = System.currentTimeMillis()
                BookingScheduler.launchProgres(applicationContext)
            }
        }, 750L)
    }

    private val sessionWatchRunnable = object : Runnable {
        override fun run() {
            if (AutomationDispatcher.isBookingInProgress()) {
                adoptPendingTokenIfPresent()
            }
            val token = activeSessionToken
            if (token == null) {
                return
            }

            // Keep the glowing blue edges + Continue Later HUD alive for the ENTIRE active session!
            if (!isAutoLoginOnlyMode && !CalibrationOverlayService.isRecordingActive) {
                workerHud?.ensureAlive()
            }

            val now = System.currentTimeMillis()

            // Pause automation cleanly while user enters manual 2FA verification code (even if switching to Authenticator/Email)
            if (isWaitingForTwoFaCode) {
                markProgress()
                outsideProgresTicks = 0
                if (isProgresInForeground()) {
                    val analysis = try {
                        analyzeCurrentScreen()
                    } catch (_: Exception) {
                        null
                    }
                    val curScreen = analysis?.screen
                    val verifiedAndProceeded = curScreen == ProgresScreen.PORTAL_HOME ||
                        curScreen == ProgresScreen.SERVICES_MENU ||
                        curScreen == ProgresScreen.BOOKING_PAGE ||
                        curScreen == ProgresScreen.MY_BOOKINGS ||
                        curScreen == ProgresScreen.OTHER_TAB ||
                        curScreen == ProgresScreen.TWO_FA
                    if (verifiedAndProceeded) {
                        twoFaLeftScreenTicks++
                        if (twoFaLeftScreenTicks >= 2) {
                            MelloLogger.i("Booking", "2FA code accepted (screen=$curScreen) — resuming booking")
                            clearTwoFaCodeWait()
                            workerHud?.setContinueButtonVisible(true)
                            lastActionTime = 0L
                            showHud(
                                "تم التحقق من الرمز ✓ استكمال الحجز...",
                                "2FA verified ✓ Resuming booking...",
                                "2FA vérifiée ✓ Reprise de la réservation..."
                            )
                            try {
                                analysis?.let { processScreen(it) }
                            } catch (e: Exception) {
                                Log.e(TAG, "Error resuming after 2FA code", e)
                            }
                            handler.postDelayed(this, 480L)
                            return
                        }
                    } else {
                        twoFaLeftScreenTicks = 0
                    }
                } else {
                    twoFaLeftScreenTicks = 0
                }

                val remainingMs = twoFaWaitDeadlineMs - now
                if (!isTwoFaGracePeriod) {
                    if (remainingMs > 0L) {
                        val fmt = formatCountdownMmSs(remainingMs)
                        showHud(
                            "أدخل رمز التحقق بخطوتين ($fmt)",
                            "Enter your 2FA code ($fmt)",
                            "Saisissez votre code 2FA ($fmt)"
                        )
                    } else {
                        isTwoFaGracePeriod = true
                        twoFaWaitDeadlineMs = now + TWO_FA_GRACE_DURATION_MS
                        val extendLabel = hudMsg(
                            "ما زلت أحاول الحصول على الرمز (+2 د)",
                            "I'm still trying to get the code (+2m)",
                            "J'essaie encore d'obtenir le code (+2 min)"
                        )
                        workerHud?.showActionButton(extendLabel) {
                            startTwoFaCodeWait(isExtension = true)
                        }
                        showHud(
                            "انتهى الوقت — سينتهي الحجز خلال 10 ث...",
                            "Time up — stopping in 10s unless extended...",
                            "Temps écoulé — arrêt dans 10s..."
                        )
                    }
                } else {
                    if (remainingMs > 0L) {
                        val sec = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                        showHud(
                            "سينتهي الانتظار خلال ${sec} ث — هل ما زلت تحاول؟",
                            "Stopping in ${sec}s — still getting the code?",
                            "Arrêt dans ${sec}s — toujours en attente du code ?"
                        )
                    } else {
                        clearTwoFaCodeWait()
                        MelloLogger.w("Booking", "2FA code wait timed out after 10s grace period — stopping booking")
                        val stopTitle = hudMsg(
                            "انتهت مهلة رمز التحقق ⚠️",
                            "2FA verification timed out ⚠️",
                            "Délai 2FA dépassé ⚠️"
                        )
                        val stopMsg = hudMsg(
                            "لم يتم إدخال رمز التحقق بخطوتين في الوقت المحدد، لذلك تم إيقاف الحجز.",
                            "2FA code was not entered in time, so booking stopped.",
                            "Le code 2FA n'a pas été saisi à temps, la réservation a été arrêtée."
                        )
                        finishSession(false, stopMsg, customTitle = stopTitle)
                        return
                    }
                }
                handler.postDelayed(this, 480L)
                return
            }

            // Inactivity stall watchdog (replaces the old broken 90s total-session timeout!)
            if (lastProgressTime > 0L && now - lastProgressTime > INACTIVITY_STALL_TIMEOUT_MS) {
                Log.w(TAG, "Session stalled for >95s in phase=$sessionPhase; attempting self-heal")
        com.mealbooker.app.data.log.MelloLogger.w("Progres", "Session stalled for >95s in phase=$sessionPhase; attempting self-heal")
                lastProgressTime = now
                recoverAndResumeProgres("inactivity_stall")
                handler.postDelayed(this, 500L)
                return
            }

            if (isBiometricBlockingProgres()) {
                outsideProgresTicks = 0
                showHud(
                    "إغلاق نافذة البصمة...",
                    "Dismissing fingerprint prompt...",
                    "Fermeture de l'empreinte..."
                )
                dismissBiometricPrompt()
                markProgress()
            } else {
                val activePkg = rootInActiveWindow?.packageName?.toString()
                val progresForeground = isProgresInForeground()

                if (progresForeground) {
                    if (activePkg == Constants.TARGET_PACKAGE) {
                        hasSeenProgresInCurrentLaunch = true
                    }
                    outsideProgresTicks = 0
                    if (!isExecutingBookingLoop && now - lastActionTime >= ACTION_COOLDOWN) {
                        try {
                            processScreen(analyzeCurrentScreen())
                        } catch (e: Exception) {
                            Log.e(TAG, "Error in sessionWatchRunnable.processScreen", e)
                        }
                    }
                } else if (!isAutoLoginOnlyMode && activePkg != packageName) {
                    // Ignore transient ColorOS/Android gesture & navigation overlays (NOT an app exit!)
                    val isTransientGestureOverlay = activePkg != null && (
                        activePkg.contains("gesture", ignoreCase = true) ||
                        activePkg.contains("navigationbar", ignoreCase = true) ||
                        activePkg == "com.oplus.exsystemservice"
                    )
                    if (isTransientGestureOverlay) {
                        outsideProgresTicks = 0
                        handler.postDelayed(this, 480L)
                        return
                    }

                    val isSystemOrBiometricFocus = activePkg == null ||
                        activePkg == "com.android.systemui" ||
                        activePkg.contains("biometric", ignoreCase = true)

                    if (isSystemOrBiometricFocus) {
                        outsideProgresTicks++
                        // CRITICAL: Only send Back for hidden BiometricPrompt AFTER PROGRES has actually
                        // appeared (or after 3s cold launch), so we NEVER press Back on PROGRES's startup splash!
                        val safeToPressBackForBiometric = hasSeenProgresInCurrentLaunch || (now - lastRelaunchTime >= 3000L)
                        if (safeToPressBackForBiometric && (outsideProgresTicks == 3 || outsideProgresTicks == 6)) {
                            showHud(
                                "إغلاق نافذة البصمة...",
                                "Dismissing fingerprint prompt...",
                                "Fermeture de l'empreinte..."
                            )
                            dismissBiometricPrompt()
                            markProgress()
                        } else if (outsideProgresTicks >= 9 && now - lastRelaunchTime >= 4200L) {
                            outsideProgresTicks = 0
                            recoverAndResumeProgres("outside_progres_system_pkg=$activePkg")
                        }
                    } else if (hasSeenProgresInCurrentLaunch || now - lastRelaunchTime >= 3800L) {
                        // Direct exit detection: PROGRES was open and user/OS exited to launcher or another app!
                        outsideProgresTicks++
                        val neededTicks = if (hasSeenProgresInCurrentLaunch) 2 else 4
                        if (outsideProgresTicks >= neededTicks) {
                            outsideProgresTicks = 0
                            recoverAndResumeProgres("outside_progres_pkg=$activePkg")
                        }
                    }
                } else {
                    outsideProgresTicks = 0
                }
            }
            handler.postDelayed(this, 480L)
        }
    }

    fun startSessionWatch() {
        // Immediately reset any leftover auto-login or stale loop flags and adopt the fresh token!
        stepGeneration++
        handler.removeCallbacksAndMessages(null)
        clearTwoFaCodeWait()
        activeSessionToken = null
        isAutoLoginOnlyMode = false
        isDryRunTestMode = false
        isManualTriggerMode = false
        isExecutingBookingLoop = false
        adoptPendingTokenIfPresent()
        dismissNotificationShadeIfNeeded()

        showHud(
            "بدأ المساعد العمل — جاري فتح بروقرس...",
            "Assistant active — opening PROGRES...",
            "Assistant actif — ouverture de PROGRES..."
        )
        handler.postDelayed(sessionWatchRunnable, 300L)
    }

    /**
     * Dismisses Android's BiometricPrompt via GLOBAL_ACTION_BACK during Record Actions mode
     * for up to ~15s after PROGRES launches so the user isn't blocked on the fingerprint sheet.
     */
    fun startRecordingBiometricWatch() {
        var ticksRemaining = 32
        var stallTicks = 0
        val runnable = object : Runnable {
            override fun run() {
                if (!CalibrationOverlayService.isRecordingActive || ticksRemaining <= 0) return
                ticksRemaining--
                val activePkg = rootInActiveWindow?.packageName?.toString()
                if (isBiometricBlockingProgres()) {
                    stallTicks = 0
                    dismissBiometricPrompt()
                } else if (activePkg != Constants.TARGET_PACKAGE && activePkg != packageName) {
                    stallTicks++
                    if (stallTicks >= 3) {
                        stallTicks = 0
                        dismissBiometricPrompt()
                    }
                } else {
                    stallTicks = 0
                    val root = findTargetAppRoot()
                    if (root != null && !hasAnyText(root, Constants.APP_LOCK_TEXTS)) {
                        // Already past lock screen inside PROGRES; stop watching
                        return
                    }
                }
                handler.postDelayed(this, 450L)
            }
        }
        handler.postDelayed(runnable, 500L)
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        Log.d(TAG, "MealBooker ProgresAccessibilityService onCreate")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        prefs = SecurePreferences(applicationContext)
        calibration = CalibrationStore(applicationContext)
        database = AppDatabase.getDatabase(applicationContext)
        createNotificationChannel()
        Log.d(TAG, "MealBooker Service Connected!")
    }

    override fun onDestroy() {
        super.onDestroy()
        hideHud()
        if (instance == this) {
            instance = null
        }
    }

    fun findTargetAppRoot(): AccessibilityNodeInfo? {
        val direct = rootInActiveWindow
        if (direct != null && direct.packageName?.toString() == Constants.TARGET_PACKAGE) {
            return direct
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                for (w in windows) {
                    val root = w.root ?: continue
                    if (root.packageName?.toString() == Constants.TARGET_PACKAGE) {
                        return root
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error iterating windows", e)
            }
        }
        return null
    }

    fun clickAt(x: Float, y: Float, callback: (() -> Unit)? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val path = Path().apply { moveTo(x, y) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 50L))
                .build()
            val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    Log.d(TAG, "clickAt COMPLETED at ($x, $y)")
                    callback?.invoke()
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Log.w(TAG, "clickAt CANCELLED at ($x, $y)")
                    callback?.invoke()
                }
            }, null)
            if (!dispatched) {
                Log.e(TAG, "dispatchGesture returned false for ($x, $y)")
                callback?.invoke()
            }
        } else {
            callback?.invoke()
        }
    }

    fun fillUsername(text: String, x: Float, y: Float) {
        val root = findTargetAppRoot() ?: return
        val editTexts = mutableListOf<AccessibilityNodeInfo>()
        findNodesByClassName(root, "android.widget.EditText", editTexts)
        Log.d(TAG, "fillUsername found ${editTexts.size} edit texts")
        if (editTexts.isNotEmpty()) {
            setTextOnNode(editTexts[0], text)
        } else {
            clickAt(x, y) {
                handler.postDelayed({
                    val updatedRoot = findTargetAppRoot() ?: return@postDelayed
                    val focused = updatedRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    if (focused != null) {
                        setTextOnNode(focused, text)
                    }
                }, 300)
            }
        }
    }

    fun fillPassword(text: String, x: Float, y: Float) {
        val root = findTargetAppRoot() ?: return
        val editTexts = mutableListOf<AccessibilityNodeInfo>()
        findNodesByClassName(root, "android.widget.EditText", editTexts)
        Log.d(TAG, "fillPassword found ${editTexts.size} edit texts")
        if (editTexts.size >= 2) {
            setTextOnNode(editTexts[1], text)
        } else if (editTexts.isNotEmpty()) {
            setTextOnNode(editTexts.last(), text)
        } else {
            clickAt(x, y) {
                handler.postDelayed({
                    val updatedRoot = findTargetAppRoot() ?: return@postDelayed
                    val focused = updatedRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    if (focused != null) {
                        setTextOnNode(focused, text)
                    }
                }, 300)
            }
        }
    }

    fun performLoginClick(x: Float, y: Float, callback: (() -> Unit)? = null) {
        val root = findTargetAppRoot() ?: return
        val loginBtn = findNodeByAnyText(root, Constants.LOGIN_BUTTON_TEXTS)
        Log.d(TAG, "performLoginClick found node: ${loginBtn != null}")
        if (loginBtn != null) {
            clickNodeOrParent(loginBtn)
            callback?.invoke()
        } else {
            clickAt(x, y, callback)
        }
    }

    // ---------- Restaurant list harvesting (reads on-screen text only, no network) ----------
    private val harvestBaseline = mutableSetOf<String>()
    private val harvestedTexts = linkedSetOf<String>()
    private var isHarvesting = false
    private val harvestRunnable = object : Runnable {
        override fun run() {
            if (!isHarvesting) return
            collectNewTexts()
            handler.postDelayed(this, 350)
        }
    }

    private fun safeWindows(): List<AccessibilityWindowInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try { windows } catch (_: Exception) { emptyList() }
        } else {
            emptyList()
        }

    fun analyzeCurrentScreen(): ScreenAnalysis {
        return ProgresScreenIntelligence.analyze(findTargetAppRoot(), safeWindows())
    }

    private fun collectScreenTexts(): List<String> {
        return analyzeCurrentScreen().allLines
    }

    private fun collectNewTexts() {
        for (t in collectScreenTexts()) {
            if (t in harvestBaseline) continue
            if (t.all { it.isDigit() || it.isWhitespace() }) continue
            harvestedTexts.add(t)
        }
    }

    /** Remember everything already visible, so only newly appearing list items are harvested. */
    fun captureHarvestBaseline() {
        harvestBaseline.clear()
        harvestBaseline.addAll(collectScreenTexts())
    }

    fun startHarvest() {
        harvestedTexts.clear()
        isHarvesting = true
        handler.removeCallbacks(harvestRunnable)
        handler.post(harvestRunnable)
    }

    fun stopHarvest(): List<String> {
        collectNewTexts()
        isHarvesting = false
        handler.removeCallbacks(harvestRunnable)
        return harvestedTexts.toList()
    }

    /**
     * Opens the restaurant dropdown and checks if items appeared.
     * If the list opens empty, closes and re-opens up to [maxAttempts] (3) times.
     * If still empty, notifies the user and schedules a retry before 12:00 AM.
     */
    fun openRestaurantListWithRetry(
        x: Float,
        y: Float,
        maxAttempts: Int = 3,
        onAttempt: ((Int, Int) -> Unit)? = null,
        onResult: (hasItems: Boolean) -> Unit
    ) {
        captureHarvestBaseline()
        harvestedTexts.clear()
        attemptOpenRestaurantList(x, y, 1, maxAttempts, onAttempt, onResult)
    }

    private fun attemptOpenRestaurantList(
        x: Float,
        y: Float,
        attempt: Int,
        maxAttempts: Int,
        onAttempt: ((Int, Int) -> Unit)?,
        onResult: (Boolean) -> Unit
    ) {
        val curScreen = detectCurrentScreen()
        if (curScreen != ProgresScreen.BOOKING_PAGE) {
            if (!CalibrationOverlayService.isRecordingActive && activeSessionToken != null && !isProgresInForeground()) {
                recoverAndResumeProgres("restaurant_list_not_in_progres")
                return
            }
            Log.w(TAG, "Not on BOOKING_PAGE before opening restaurant list (screen=$curScreen)")
            onResult(false)
            return
        }
        markProgress()
        onAttempt?.invoke(attempt, maxAttempts)
        val targetPoint = when {
            attempt == 1 -> Pair(x, y)
            attempt == 2 -> {
                val metrics = resources.displayMetrics
                val saved = calibration.getPoint(CalibrationStore.KEY_RESTAURANT_DROPDOWN)
                val fb = Pair(
                    saved?.x ?: (540f * metrics.widthPixels / 1080f),
                    saved?.y ?: (860f * metrics.heightPixels / 2400f)
                )
                if (kotlin.math.abs(fb.first - x) > 8f || kotlin.math.abs(fb.second - y) > 8f) fb
                else resolveDynamicRestaurantDropdownPoint(analyzeCurrentScreen())
            }
            else -> resolveDynamicRestaurantDropdownPoint(analyzeCurrentScreen())
        }
        val tx = targetPoint.first
        val ty = targetPoint.second
        showHud(
            "فتح قائمة المطاعم (محاولة $attempt/$maxAttempts)...",
            "Opening restaurant list (attempt $attempt/$maxAttempts)...",
            "Ouverture de la liste (tentative $attempt/$maxAttempts)..."
        )
        Log.d(TAG, "Tapping restaurant dropdown (attempt $attempt/$maxAttempts) at ($tx, $ty)")
        MelloLogger.i("Booking", "Opening restaurant list attempt $attempt/$maxAttempts at (${tx.toInt()}, ${ty.toInt()})")
        // Tap the resolved dropdown coordinate directly so it never hits the non-clickable label above it
        clickAt(tx, ty) {
            // Wait 2s pacing, then check/countdown for list items to load
            countdownBeforeCheckingList(x, y, attempt, maxAttempts, waitSec = 2, onAttempt = onAttempt, onResult = onResult)
        }
    }

    private fun countdownBeforeCheckingList(
        x: Float,
        y: Float,
        attempt: Int,
        maxAttempts: Int,
        waitSec: Int,
        onAttempt: ((Int, Int) -> Unit)?,
        onResult: (Boolean) -> Unit
    ) {
        if (waitSec > 0) {
            showHud(
                "انتظار فتح القائمة وتحميل المطاعم (${waitSec} ث)...",
                "Waiting for restaurant list to open (${waitSec}s)...",
                "Attente de l'ouverture de la liste (${waitSec}s)..."
            )
            handler.postDelayed({
                countdownBeforeCheckingList(x, y, attempt, maxAttempts, waitSec - 1, onAttempt, onResult)
            }, 1000L)
        } else {
            waitForListItems(x, y, attempt, maxAttempts, secondsLeft = 3, onAttempt = onAttempt, onResult = onResult)
        }
    }

    /**
     * Taps (x, y), waits 2 seconds, reads the page to verify something changed compared to before,
     * and retries up to [maxAttempts] if nothing changed before moving on.
     */
    private fun clickPointAndVerifyChange(
        x: Float,
        y: Float,
        arLabel: String,
        enLabel: String,
        frLabel: String,
        attempt: Int = 1,
        maxAttempts: Int = 3,
        onDone: (Boolean) -> Unit
    ) {
        val beforeTexts = collectScreenTexts().toSet()
        showHud(
            "$arLabel (محاولة $attempt/$maxAttempts)...",
            "$enLabel (attempt $attempt/$maxAttempts)...",
            "$frLabel (tentative $attempt/$maxAttempts)..."
        )
        clickAt(x, y) {
            handler.postDelayed({
                val afterTexts = collectScreenTexts().toSet()
                val changed = afterTexts != beforeTexts
                if (changed) {
                    showHud(
                        "تم التحقق من التغيير ✓ الانتظار للخطوة التالية...",
                        "Change verified ✓ Waiting for next step...",
                        "Changement vérifié ✓ Étape suivante..."
                    )
                    onDone(true)
                } else if (attempt < maxAttempts) {
                    showHud(
                        "لم يتغير شيء على الشاشة — إعادة المحاولة (${attempt + 1}/$maxAttempts)...",
                        "Nothing changed on screen — retrying (${attempt + 1}/$maxAttempts)...",
                        "Aucun changement — nouvelle tentative (${attempt + 1}/$maxAttempts)..."
                    )
                    clickPointAndVerifyChange(x, y, arLabel, enLabel, frLabel, attempt + 1, maxAttempts, onDone)
                } else {
                    Log.w(TAG, "No screen change detected after $maxAttempts attempts for $enLabel")
                    onDone(false)
                }
            }, BOOKING_STEP_DELAY)
        }
    }

    private fun waitForListItems(
        x: Float,
        y: Float,
        attempt: Int,
        maxAttempts: Int,
        secondsLeft: Int,
        onAttempt: ((Int, Int) -> Unit)?,
        onResult: (Boolean) -> Unit
    ) {
        harvestedTexts.clear()
        collectNewTexts()
        val noDataMarkers = listOf("no data found", "لا توجد بيانات", "aucune donnée")
        val placeholderHints = listOf(
            "اختر مطعم", "اختر مطعماً", "اختر مطعما", "اختر المطعم",
            "choose restaurant", "choose a restaurant",
            "select restaurant", "select a restaurant",
            "choisir un restaurant", "sélectionner un restaurant"
        )
        val hasNoDataMessage = harvestedTexts.any { txt ->
            val lower = txt.lowercase()
            noDataMarkers.any { lower.contains(it) }
        }
        val validItems = harvestedTexts.filterNot { txt ->
            val lower = txt.lowercase()
            noDataMarkers.any { lower.contains(it) } ||
                placeholderHints.any { h -> lower.contains(h) }
        }
        val screenNow = analyzeCurrentScreen()

        if (!hasNoDataMessage && (validItems.isNotEmpty() || screenNow.isRestaurantPickerOpen)) {
            Log.d(TAG, "Restaurant list loaded with ${validItems.size} visible items (pickerOpen=${screenNow.isRestaurantPickerOpen})")
            MelloLogger.i("Booking", "Restaurant list loaded (${validItems.size} new items, pickerOpen=${screenNow.isRestaurantPickerOpen})")
            showHud(
                "تم تحميل قائمة المطاعم (${validItems.size} عناصر)، جاري التحديد...",
                "Restaurant list loaded (${validItems.size} items), selecting...",
                "Liste chargée (${validItems.size} éléments), sélection..."
            )
            // Let list animation fully settle before scrolling/tapping
            handler.postDelayed({ onResult(true) }, 750L)
            return
        }

        if (!hasNoDataMessage && secondsLeft > 0) {
            showHud(
                "يبدو أن القائمة لم تتحمل بعد، الانتظار ${secondsLeft} ث...",
                "Looks like the list didn't load yet, waiting ${secondsLeft}s...",
                "La liste n'est pas encore chargée, attente ${secondsLeft}s..."
            )
            handler.postDelayed({
                waitForListItems(x, y, attempt, maxAttempts, secondsLeft - 1, onAttempt, onResult)
            }, 1000L)
            return
        }

        if (attempt < maxAttempts) {
            Log.w(TAG, "Restaurant list empty/no-data on attempt $attempt (noData=$hasNoDataMessage), closing and retrying...")
            MelloLogger.w("Booking", "Restaurant list empty/no-data on attempt $attempt (noData=$hasNoDataMessage), retrying")
            showHud(
                "القائمة فارغة — إغلاق وإعادة المحاولة (${attempt + 1}/$maxAttempts)...",
                "List empty — closing and retrying (${attempt + 1}/$maxAttempts)...",
                "Liste vide — fermeture et nouvelle tentative (${attempt + 1}/$maxAttempts)..."
            )
            closeOpenList {
                ensureOnBookingPage { onPage ->
                    if (onPage) {
                        attemptOpenRestaurantList(x, y, attempt + 1, maxAttempts, onAttempt, onResult)
                    } else {
                        onResult(false)
                    }
                }
            }
        } else {
            Log.e(TAG, "Restaurant list remained empty/no-data after $maxAttempts attempts")
        com.mealbooker.app.data.log.MelloLogger.e("Progres", "Restaurant list remained empty/no-data after $maxAttempts attempts")
            closeOpenList { onResult(false) }
        }
    }

    /**
     * Closes the opened restaurant list. If closing it accidentally leaves the booking page,
     * navigates back into it through the "الإطعام" card.
     */
    fun closeOpenList(onDone: (() -> Unit)? = null) {
        performGlobalAction(GLOBAL_ACTION_BACK)
        handler.postDelayed({
            val root = findTargetAppRoot()
            val onBookingPage = root != null && hasAnyText(root, Constants.BOOKING_PAGE_TEXTS)
            if (!onBookingPage && root != null) {
                val meals = findNodeByAnyText(root, Constants.MEALS_CARD_TEXTS)
                if (meals != null) clickNodeOrParent(meals)
            }
            handler.postDelayed({ onDone?.invoke() }, 900)
        }, 700)
    }

    fun detectCurrentScreen(): ProgresScreen {
        return analyzeCurrentScreen().screen
    }

    /**
     * Returns true if PROGRES is currently in the foreground (including when a system
     * biometric dialog is sitting directly on top of PROGRES).
     */
    fun isProgresInForeground(): Boolean {
        val activePkg = rootInActiveWindow?.packageName?.toString()
        if (activePkg == Constants.TARGET_PACKAGE) return true
        // During Flutter modal dialog open/close animations (e.g. booking confirmation OK popup),
        // rootInActiveWindow can briefly be null even though PROGRES is still the active app window.
        if (activePkg == null) {
            val winList = try { windows } catch (_: Exception) { emptyList() }
            if (winList.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.root?.packageName?.toString() == Constants.TARGET_PACKAGE }) {
                return true
            }
        }
        return isBiometricBlockingProgres()
    }

    /**
     * Returns true when PROGRES is in the foreground stack AND a system biometric
     * window (e.g. Android's BiometricPrompt fingerprint dialog) is currently on top.
     */
    fun isBiometricBlockingProgres(): Boolean {
        val activePkg = rootInActiveWindow?.packageName?.toString()
        if (activePkg == Constants.TARGET_PACKAGE) return false

        val winList = try { windows } catch (_: Exception) { emptyList() }
        val hasBiometricWindow = winList.any { w ->
            val title = w.title?.toString().orEmpty()
            val pkg = w.root?.packageName?.toString().orEmpty()
            title.contains("Biometric", ignoreCase = true) ||
                title.contains("Fingerprint", ignoreCase = true) ||
                pkg.contains("biometric", ignoreCase = true)
        }
        val progresInWindows = winList.any { it.root?.packageName?.toString() == Constants.TARGET_PACKAGE }
        if (hasBiometricWindow && (progresInWindows || findTargetAppRoot() != null)) {
            return true
        }

        val progresRoot = findTargetAppRoot() ?: return false
        return progresRoot.packageName?.toString() == Constants.TARGET_PACKAGE &&
            (hasAnyText(progresRoot, Constants.APP_LOCK_TEXTS) ||
                activePkg == "com.android.systemui")
    }

    /**
     * Dismisses Android's system fingerprint dialog via GLOBAL_ACTION_BACK,
     * which cleanly closes BiometricPrompt and returns focus to PROGRES's App Lock screen.
     */
    fun dismissBiometricPrompt() {
        val now = System.currentTimeMillis()
        if (now - lastBiometricDismissTime < 1200L) return
        lastBiometricDismissTime = now

        Log.d(TAG, "System biometric prompt blocking PROGRES — pressing GLOBAL_ACTION_BACK")
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    fun switchToPasswordLogin(callback: (() -> Unit)? = null) {
        if (isBiometricBlockingProgres()) {
            dismissBiometricPrompt()
            handler.postDelayed({
                val calibrated = calibration.getPoint(CalibrationStore.KEY_LOCK_USE_PASSWORD)
                val metrics = resources.displayMetrics
                val fallbackX = calibrated?.x ?: (480f * metrics.widthPixels / 1080f)
                val fallbackY = calibrated?.y ?: (1835f * metrics.heightPixels / 2400f)
                clickTargetElement(Constants.LOGIN_WITH_PASSWORD_TEXTS, fallbackX, fallbackY, callback)
            }, 650L)
            return
        }
        val calibrated = calibration.getPoint(CalibrationStore.KEY_LOCK_USE_PASSWORD)
        val metrics = resources.displayMetrics
        val fallbackX = calibrated?.x ?: (480f * metrics.widthPixels / 1080f)
        val fallbackY = calibrated?.y ?: (1835f * metrics.heightPixels / 2400f)
        clickTargetElement(Constants.LOGIN_WITH_PASSWORD_TEXTS, fallbackX, fallbackY, callback)
    }

    fun clickTargetElement(texts: List<String>, x: Float, y: Float, callback: (() -> Unit)? = null) {
        val analysis = analyzeCurrentScreen()
        val best = ProgresScreenIntelligence.findBestTargetNode(
            analysis = analysis,
            targets = texts,
            screenHeight = resources.displayMetrics.heightPixels
        )
        Log.d(TAG, "clickTargetElement for $texts found bestNode: ${best != null}")
        if (best != null) {
            val clicked = clickNodeOrParent(best.node)
            if (best.bounds.width() > 0 && best.bounds.height() > 0 && !clicked) {
                clickAt(best.bounds.exactCenterX(), best.bounds.exactCenterY(), callback)
            } else {
                callback?.invoke()
            }
        } else {
            clickAt(x, y, callback)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return

        // Only inspect SystemUI/biometric overlays during an active session to dismiss BiometricPrompt
        if (pkg != Constants.TARGET_PACKAGE) {
            val isSystemBiometricOverlay = pkg == "com.android.systemui" ||
                pkg.contains("biometric", ignoreCase = true)
            if (isSystemBiometricOverlay &&
                (activeSessionToken != null || AutomationDispatcher.isBookingInProgress()) &&
                isBiometricBlockingProgres()
            ) {
                dismissBiometricPrompt()
            }
            return
        }

        // While waiting for manual 2FA code entry, sessionWatchRunnable owns detection & countdown
        if (isWaitingForTwoFaCode) {
            return
        }

        // If user is in manual Calibration/Recorder mode, NEVER auto-run background login or booking!
        if (CalibrationOverlayService.isRecordingActive) {
            return
        }

        // 1. Adopt pending Automation Token if one was issued
        if (AutomationDispatcher.isBookingInProgress()) {
            adoptPendingTokenIfPresent()
        }

        val hasFullSession = activeSessionToken != null && !isAutoLoginOnlyMode
        if (!hasFullSession && activeSessionToken == null) {
            if (prefs.autoLoginOnlyEnabled) {
                // Background user opened PROGRES normally -> allow one-shot auto-login only on Login screen
                isAutoLoginOnlyMode = true
                isDryRunTestMode = false
            } else {
                return
            }
        }

        val currentTime = System.currentTimeMillis()
        if (isExecutingBookingLoop) {
            return
        }
        if (currentTime - lastActionTime < ACTION_COOLDOWN) {
            return
        }

        try {
            val analysis = analyzeCurrentScreen()
            if (isAutoLoginOnlyMode && activeSessionToken == null && analysis.screen != ProgresScreen.LOGIN) {
                // Reset transient auto-login flag immediately if user is NOT on Login screen so it never sticks!
                isAutoLoginOnlyMode = false
                return
            }
            processScreen(analysis)
        } catch (e: Exception) {
            Log.e(TAG, "Error in processScreen", e)
        com.mealbooker.app.data.log.MelloLogger.e("Progres", "Error in processScreen", e)
        }
    }

    private fun hasAnyText(root: AccessibilityNodeInfo, texts: List<String>): Boolean {
        val analysis = ProgresScreenIntelligence.analyze(root, safeWindows())
        return analysis.allLines.any { line -> texts.any { t -> line.contains(t, ignoreCase = true) } }
    }

    private fun findNodeByAnyText(root: AccessibilityNodeInfo, texts: List<String>): AccessibilityNodeInfo? {
        val analysis = ProgresScreenIntelligence.analyze(root, safeWindows())
        return ProgresScreenIntelligence.findBestTargetNode(
            analysis = analysis,
            targets = texts,
            screenHeight = resources.displayMetrics.heightPixels
        )?.node
    }

    private fun tapPointOrDefault(key: String, defX1080: Float, defY2400: Float, callback: (() -> Unit)? = null) {
        val metrics = resources.displayMetrics
        val saved = calibration.getPoint(key)
        val x = saved?.x ?: (defX1080 * metrics.widthPixels / 1080f)
        val y = saved?.y ?: (defY2400 * metrics.heightPixels / 2400f)
        clickAt(x, y, callback)
    }

    private fun processScreen(analysis: ScreenAnalysis) {
        if (isExecutingBookingLoop) return
        val now = System.currentTimeMillis()
        val screen = analysis.screen
        if (screen == ProgresScreen.NOT_IN_PROGRES) return

        // Hide "Continue Later" ONLY on the 2FA setup prompt so it never overlaps "لاحقاً"
        if (!isAutoLoginOnlyMode && activeSessionToken != null) {
            workerHud?.setContinueButtonVisible(screen != ProgresScreen.TWO_FA)
        }

        // If PROGRES warm-resumed directly onto MY_BOOKINGS while we were in FINAL_VERIFICATION, resume immediately!
        if (!isAutoLoginOnlyMode && sessionPhase == SessionPhase.FINAL_VERIFICATION && screen == ProgresScreen.MY_BOOKINGS) {
            Log.d(TAG, "Resumed directly on MY_BOOKINGS during FINAL_VERIFICATION!")
            isExecutingBookingLoop = true
            markProgress()
            showHud(
                "استكمال التحقق من حجوزاتي...",
                "Resuming reservation verification...",
                "Reprise de la vérification..."
            )
            postStep(800L) {
                readAndMirrorBookings()
            }
            lastActionTime = now
            return
        }

        // Screen 0: App Lock / Biometric Prompt ("التطبيق مقفل") -> switch to password login
        if (!isAutoLoginOnlyMode && screen == ProgresScreen.APP_LOCKED) {
            Log.d(TAG, "Detected App Lock Screen - switching to password login")
            markProgress()
            showHud("التحويل للدخول بكلمة المرور...", "Switching to password login...", "Passage au mot de passe...")
            switchToPasswordLogin()
            lastActionTime = now
            return
        }

        // Screen 1a: Active 2FA Verification Code Entry -> pause and give user 2 minutes (+ extend option)
        if (!isAutoLoginOnlyMode && screen == ProgresScreen.TWO_FA_CODE) {
            if (!isWaitingForTwoFaCode) {
                startTwoFaCodeWait(isExtension = false)
            }
            lastActionTime = now
            return
        }

        // Screen 1b: Optional 2FA Setup Prompt — evaluated BEFORE Login; strictly ONE live action per tick (no blind delayed taps!)
        if (!isAutoLoginOnlyMode && screen == ProgresScreen.TWO_FA) {
            if (analysis.progressBarCount > 0) {
                showHud("انتظار تحميل شاشة المصادقة...", "Waiting for 2FA screen...", "Chargement 2FA...")
                return
            }
            twoFaSkipAttempts++
            markProgress()
            Log.d(TAG, "Detected 2FA Screen (attempt $twoFaSkipAttempts) - Skipping")
            showHud(
                "تخطي شاشة المصادقة الثنائية...",
                "Skipping 2FA prompt...",
                "Ignorer la 2FA..."
            )
            val metrics = resources.displayMetrics
            val bestLater = ProgresScreenIntelligence.findBestTargetNode(
                analysis = analysis,
                targets = Constants.TWO_FA_LATER_TEXTS,
                preferBottomHalf = true,
                screenHeight = metrics.heightPixels
            )
            when (twoFaSkipAttempts) {
                1 -> {
                    // Attempt 1: clean semantic node click only (never overlaps bottom nav bar!)
                    if (bestLater != null) {
                        clickNodeOrParent(bestLater.node)
                    } else {
                        tapPointOrDefault(CalibrationStore.KEY_2FA_SKIP, 540f, 2138f)
                    }
                }
                2 -> {
                    // Attempt 2: coordinate tap on "لاحقاً" (prefer calibrated Y if node sits in bottom gesture edge)
                    if (bestLater != null && bestLater.bounds.width() > 0 && bestLater.bounds.height() > 0 &&
                        bestLater.bounds.exactCenterY() < metrics.heightPixels * 0.90f
                    ) {
                        clickAt(bestLater.bounds.exactCenterX(), bestLater.bounds.exactCenterY())
                    } else {
                        tapPointOrDefault(CalibrationStore.KEY_2FA_SKIP, 540f, 2138f)
                    }
                }
                else -> {
                    // Attempt 3+: single clean GLOBAL_ACTION_BACK (NEVER queue a follow-up tap that could hit My Card!)
                    performGlobalAction(GLOBAL_ACTION_BACK)
                }
            }
            lastActionTime = now + 350L
            return
        }

        // Screen 2: Login Screen (Support EN / AR / FR + Flutter editable semantics)
        if (screen == ProgresScreen.LOGIN) {
            if (isAutoLoginOnlyMode && now - lastAutoLoginTime < 5000L) {
                return
            }
            if (!isAutoLoginOnlyMode && !isDryRunTestMode) {
                enterTemporaryDnd()
            }
            Log.d(TAG, "Detected Login Screen")
            markProgress()
            showHud("إدخال بيانات الدخول وتسجيل الدخول...", "Entering credentials & logging in...", "Saisie des identifiants et connexion...")

            val editableNodes = analysis.nodes
                .filter { it.isEditable || it.className.contains("EditText", ignoreCase = true) }
                .sortedBy { it.bounds.top }
                .map { it.node }

            val studentId = prefs.studentId
            val password = prefs.password

            if (studentId.isNotBlank() && password.isNotBlank()) {
                if (editableNodes.size >= 2) {
                    val userField = editableNodes[0]
                    val passField = editableNodes[1]
                    if (isAutoLoginOnlyMode) {
                        lastAutoLoginTime = now
                    }

                    setTextOnNode(userField, studentId)
                    handler.postDelayed({
                        setTextOnNode(passField, password)
                    }, 250L)

                    handler.postDelayed({
                        val curAnalysis = analyzeCurrentScreen()
                        val strictLoginTexts = listOf("تسجيل الدخول", "LOGIN", "Login", "Se connecter", "Connexion")
                        val loginTarget = ProgresScreenIntelligence.findBestTargetNode(
                            analysis = curAnalysis,
                            targets = strictLoginTexts,
                            preferBottomHalf = true,
                            screenHeight = resources.displayMetrics.heightPixels
                        )
                        if (loginTarget != null) {
                            clickNodeOrParent(loginTarget.node)
                            if (loginTarget.bounds.width() > 0 && loginTarget.bounds.height() > 0) {
                                handler.postDelayed({
                                    if (detectCurrentScreen() == ProgresScreen.LOGIN) {
                                        clickAt(loginTarget.bounds.exactCenterX(), loginTarget.bounds.exactCenterY())
                                    }
                                }, 350L)
                            }
                        } else {
                            tapPointOrDefault(CalibrationStore.KEY_LOGIN_BUTTON, 540f, 1840f)
                        }
                        lastActionTime = System.currentTimeMillis()

                        if (isAutoLoginOnlyMode) {
                            Log.d(TAG, "Auto-login completed. Stopping automation immediately.")
                            activeSessionToken = null
                            isAutoLoginOnlyMode = false
                        }
                    }, 650L)
                    lastActionTime = now
                    return
                } else {
                    // Fallback coordinate-based fill if Flutter hasn't exposed EditText nodes yet
                    val metrics = resources.displayMetrics
                    val ux = calibration.getPoint(CalibrationStore.KEY_USERNAME_FIELD)?.x ?: (540f * metrics.widthPixels / 1080f)
                    val uy = calibration.getPoint(CalibrationStore.KEY_USERNAME_FIELD)?.y ?: (1310f * metrics.heightPixels / 2400f)
                    val px = calibration.getPoint(CalibrationStore.KEY_PASSWORD_FIELD)?.x ?: (540f * metrics.widthPixels / 1080f)
                    val py = calibration.getPoint(CalibrationStore.KEY_PASSWORD_FIELD)?.y ?: (1615f * metrics.heightPixels / 2400f)
                    fillUsername(studentId, ux, uy)
                    handler.postDelayed({
                        fillPassword(password, px, py)
                        handler.postDelayed({
                            tapPointOrDefault(CalibrationStore.KEY_LOGIN_BUTTON, 540f, 1840f)
                            if (isAutoLoginOnlyMode) {
                                activeSessionToken = null
                                isAutoLoginOnlyMode = false
                            }
                        }, 550L)
                    }, 450L)
                    lastActionTime = now
                    return
                }
            }
        }

        // If user only wanted auto-login, never touch services or meals!
        if (isAutoLoginOnlyMode) {
            return
        }

        // Dismiss any blocking modal alert during navigation
        if (analysis.popupKind != ProgresPopupKind.NONE) {
            markProgress()
            dismissPopupIfPresent {}
            lastActionTime = now
            return
        }

        // Screen 2b: Landed on My Card / Profile tab -> navigate cleanly back to Home ("الرئيسية")!
        if (screen == ProgresScreen.OTHER_TAB) {
            twoFaSkipAttempts = 0
            markProgress()
            Log.d(TAG, "Detected OTHER_TAB (My Card / Profile) — routing back to Portal Home")
            showHud("العودة إلى الصفحة الرئيسية...", "Returning to Portal Home...", "Retour à l'accueil...")
            val homeTab = ProgresScreenIntelligence.findBestTargetNode(
                analysis = analysis,
                targets = listOf("الرئيسية", "Home", "Accueil"),
                preferBottomHalf = true,
                screenHeight = resources.displayMetrics.heightPixels
            )
            if (homeTab != null) {
                val clicked = clickNodeOrParent(homeTab.node)
                if (!clicked && homeTab.bounds.width() > 0 && homeTab.bounds.height() > 0) {
                    clickAt(homeTab.bounds.exactCenterX(), homeTab.bounds.exactCenterY())
                }
            } else {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
            lastActionTime = now + 250L
            return
        }

        // Screen 3: Portal Home ("خدمات جامعية") — single live action, wait if loading!
        if (screen == ProgresScreen.PORTAL_HOME) {
            if (analysis.progressBarCount > 0) return
            twoFaSkipAttempts = 0
            markProgress()
            Log.d(TAG, "Navigating to University Services")
            showHud("فتح بطاقة الخدمات الجامعية...", "Opening University Services...", "Ouverture des Services universitaires...")
            val bestServices = ProgresScreenIntelligence.findBestTargetNode(
                analysis = analysis,
                targets = Constants.SERVICES_CARD_TEXTS,
                screenHeight = resources.displayMetrics.heightPixels
            )
            if (bestServices != null) {
                val clicked = clickNodeOrParent(bestServices.node)
                if (!clicked && bestServices.bounds.width() > 0 && bestServices.bounds.height() > 0) {
                    clickAt(bestServices.bounds.exactCenterX(), bestServices.bounds.exactCenterY())
                }
            } else {
                tapPointOrDefault(CalibrationStore.KEY_SERVICES_CARD, 275f, 1860f)
            }
            lastActionTime = now + 200L
            return
        }

        // Screen 4: Services Screen ("الإطعام") — single live action, wait if loading!
        if (screen == ProgresScreen.SERVICES_MENU) {
            if (analysis.progressBarCount > 0) return
            twoFaSkipAttempts = 0
            markProgress()
            Log.d(TAG, "Navigating to Meals / Catering")
            showHud("فتح صفحة الإطعام...", "Opening Meals page...", "Ouverture de la Restauration...")
            val bestMeals = ProgresScreenIntelligence.findBestTargetNode(
                analysis = analysis,
                targets = Constants.MEALS_CARD_TEXTS,
                screenHeight = resources.displayMetrics.heightPixels
            )
            if (bestMeals != null) {
                val clicked = clickNodeOrParent(bestMeals.node)
                if (!clicked && bestMeals.bounds.width() > 0 && bestMeals.bounds.height() > 0) {
                    clickAt(bestMeals.bounds.exactCenterX(), bestMeals.bounds.exactCenterY())
                }
            } else {
                tapPointOrDefault(CalibrationStore.KEY_MEALS_CARD, 270f, 670f)
            }
            lastActionTime = now + 200L
            return
        }

        // Screen 4b: If PROGRES is sitting on MY_BOOKINGS during an earlier phase, exit back to BOOKING_PAGE
        if (screen == ProgresScreen.MY_BOOKINGS) {
            markProgress()
            val metrics = resources.displayMetrics
            val savedExit = calibration.getPoint(CalibrationStore.KEY_EXIT_RESERVATIONS)
            val ex = savedExit?.x ?: (92f * metrics.widthPixels / 1080f)
            val ey = savedExit?.y ?: (132f * metrics.heightPixels / 2400f)
            exitMyBookingsSafely(ex, ey) {}
            lastActionTime = now
            return
        }

        // Screen 4c: Loading / route transition — wait calmly without pressing Back!
        if (screen == ProgresScreen.LOADING) {
            showHud(
                "جاري تحميل الصفحة في بروقرس...",
                "Waiting for PROGRES page to load...",
                "Chargement de la page PROGRES..."
            )
            return
        }

        // Screen 5: Booking Screen -> Start or Resume from exact SessionPhase!
        if (screen == ProgresScreen.BOOKING_PAGE) {
            twoFaSkipAttempts = 0
            markProgress()
            Log.d(TAG, "Detected Booking Screen! Resuming phase=$sessionPhase, batchIdx=$currentBatchIndex")
            isExecutingBookingLoop = true
            if (analysis.isRestaurantPickerOpen) {
                closeOpenList {
                    postStep(800L) { resumeOrStartOnBookingPage() }
                }
            } else {
                showHud(
                    "تم الوصول لصفحة الحجز — تحضير الخطوة...",
                    "Booking page ready — preparing next step...",
                    "Page de réservation prête..."
                )
                postStep(BOOKING_STEP_DELAY) {
                    resumeOrStartOnBookingPage()
                }
            }
            lastActionTime = now
            return
        }
    }

    /**
     * Resumes or starts the exact active [sessionPhase] once on [ProgresScreen.BOOKING_PAGE].
     * Guarantees already-completed batches are NEVER repeated if PROGRES was closed & reopened!
     */
    private fun resumeOrStartOnBookingPage() {
        if (isDryRunTestMode || sessionPhase == SessionPhase.DRY_RUN_TEST) {
            sessionPhase = SessionPhase.DRY_RUN_TEST
            executeDryRunTestSequence()
            return
        }
        when (sessionPhase) {
            SessionPhase.NAVIGATING_TO_BOOKING,
            SessionPhase.INITIAL_RESERVATION_CHECK -> {
                sessionPhase = SessionPhase.INITIAL_RESERVATION_CHECK
                val root = findTargetAppRoot()
                if (root == null) {
                    recoverAndResumeProgres("missing_root_on_booking_start")
                } else {
                    executeSequentialMealBatchLoop(root)
                }
            }
            SessionPhase.EXECUTING_BATCHES -> {
                if (lastBookedPlan.isEmpty()) {
                    sessionPhase = SessionPhase.INITIAL_RESERVATION_CHECK
                    val root = findTargetAppRoot() ?: run {
                        recoverAndResumeProgres("missing_root_on_batch_resume")
                        return
                    }
                    executeSequentialMealBatchLoop(root)
                } else {
                    showHud(
                        "استكمال حجز الوجبات من الدفعة ${currentBatchIndex + 1}/${lastBookedPlan.size}...",
                        "Resuming meal batches (${currentBatchIndex + 1}/${lastBookedPlan.size})...",
                        "Reprise des réservations (${currentBatchIndex + 1}/${lastBookedPlan.size})..."
                    )
                    runSmartBatch(lastBookedPlan, currentBatchIndex)
                }
            }
            SessionPhase.FINAL_VERIFICATION -> {
                showHud(
                    "استكمال التحقق النهائي من حجوزاتي...",
                    "Resuming final reservation verification...",
                    "Reprise de la vérification finale..."
                )
                readAndMirrorBookings()
            }
            SessionPhase.DRY_RUN_TEST -> executeDryRunTestSequence()
        }
    }

    /**
     * Replays all recorded steps on the booking page without clicking Confirm,
     * pacing 2 seconds between every step and verifying screen changes.
     */
    private fun executeDryRunTestSequence() {
        val metrics = resources.displayMetrics
        val sx = metrics.widthPixels / 1080f
        val sy = metrics.heightPixels / 2400f

        fun pt(key: String, defX: Float, defY: Float): Pair<Float, Float> {
            val saved = calibration.getPoint(key)
            return Pair(saved?.x ?: (defX * sx), saved?.y ?: (defY * sy))
        }

        val (d2x, d2y) = pt(CalibrationStore.KEY_DAY_CARD_2, 540f, 554f)
        val (d3x, d3y) = pt(CalibrationStore.KEY_DAY_CARD_3, 870f, 554f)
        val (rx, ry) = pt(CalibrationStore.KEY_RESTAURANT_DROPDOWN, 540f, 860f)
        val (bx, by) = pt(CalibrationStore.KEY_MEAL_BREAKFAST, 890f, 1218f)
        val (lx, ly) = pt(CalibrationStore.KEY_MEAL_LUNCH, 540f, 1218f)
        val (dx, dy) = pt(CalibrationStore.KEY_MEAL_DINNER, 186f, 1218f)
        val (mbx, mby) = pt(CalibrationStore.KEY_MY_BOOKINGS, 540f, 1750f)
        val (ex, ey) = pt(CalibrationStore.KEY_EXIT_RESERVATIONS, 92f, 132f)

        showHud("تحديد اليوم الثاني...", "Selecting Day 2...", "Sélection du jour 2...")
        clickAt(d2x, d2y) {
            handler.postDelayed({
                showHud("تحديد اليوم الثالث...", "Selecting Day 3...", "Sélection du jour 3...")
                clickAt(d3x, d3y) {
                    handler.postDelayed({
                        openRestaurantListWithRetry(rx, ry, maxAttempts = 3) { _ ->
                            handler.postDelayed({
                                showHud("إغلاق قائمة المطاعم...", "Closing restaurant list...", "Fermeture de la liste...")
                                closeOpenList {
                                    handler.postDelayed({
                                        showHud("اختبار زر الفطور...", "Testing Breakfast button...", "Test Petit-déjeuner...")
                                        clickAt(bx, by) {
                                            handler.postDelayed({
                                                showHud("اختبار زر الغداء...", "Testing Lunch button...", "Test Déjeuner...")
                                                clickAt(lx, ly) {
                                                    handler.postDelayed({
                                                        showHud("اختبار زر العشاء...", "Testing Dinner button...", "Test Dîner...")
                                                        clickAt(dx, dy) {
                                                            handler.postDelayed({
                                                                openMyBookingsSafely(mbx, mby) { opened ->
                                                                    if (opened) {
                                                                        scrollAndCollectAllBookings { _ ->
                                                                            exitMyBookingsSafely(ex, ey) {
                                                                                finishDryRunTest()
                                                                            }
                                                                        }
                                                                    } else {
                                                                        finishDryRunTest()
                                                                    }
                                                                }
                                                            }, BOOKING_STEP_DELAY)
                                                        }
                                                    }, BOOKING_STEP_DELAY)
                                                }
                                            }, BOOKING_STEP_DELAY)
                                        }
                                    }, BOOKING_STEP_DELAY)
                                }
                            }, BOOKING_STEP_DELAY)
                        }
                    }, BOOKING_STEP_DELAY)
                }
            }, BOOKING_STEP_DELAY)
        }
    }

    private fun finishDryRunTest() {
        stepGeneration++
        handler.removeCallbacks(sessionWatchRunnable)
        clearTwoFaCodeWait()
        activeSessionToken = null
        isAutoLoginOnlyMode = false
        isDryRunTestMode = false
        isManualTriggerMode = false
        isExecutingBookingLoop = false
        sessionPhase = SessionPhase.NAVIGATING_TO_BOOKING
        currentBatchIndex = 0
        hideHud()

        val lang = prefs.appLanguage
        val title = when (lang) {
            "fr" -> "Mello: Test terminé ✓"
            "en" -> "Mello: Dry-Run Test Passed ✓"
            else -> "Mello: اكتمل الاختبار بنجاح ✓"
        }
        val msg = when (lang) {
            "fr" -> "Toutes les étapes ont été exécutées sans réservation réelle."
            "en" -> "All recorded steps replayed cleanly without confirming any booking."
            else -> "تمت تجربة جميع الخطوات المسجلة بنجاح دون إجراء أي حجز فعلي."
        }
        showNotification(title, msg)

        val returnIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }
        try {
            startActivity(returnIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to return to MainActivity", e)
        }
    }

    /**
     * Checks whether each of the 3 day cards is currently selected (green background,
     * works in both Dark and Light PROGRES themes) using API 30+ AccessibilityService.takeScreenshot.
     */
    private fun readDayCardGreenStates(
        dayPoints: List<Pair<Float, Float>>,
        onResult: (List<Boolean>) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            // Fallback for Android 8-10: assume Day 1 starts selected
            onResult(listOf(true, false, false))
            return
        }
        if (!isProgresInForeground() || findTargetAppRoot() == null) {
            onResult(listOf(true, false, false))
            return
        }
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        var hwBitmap: Bitmap? = null
                        var swBitmap: Bitmap? = null
                        try {
                            hwBitmap = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            swBitmap = hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                            if (swBitmap == null) {
                                onResult(listOf(true, false, false))
                                return
                            }
                            val states = dayPoints.map { (cx, cy) ->
                                isPointGreen(swBitmap, cx, cy)
                            }
                            Log.d(TAG, "Day card green states: $states")
                            onResult(states)
                        } catch (e: Exception) {
                            Log.w(TAG, "Screenshot pixel check failed", e)
                            onResult(listOf(true, false, false))
                        } finally {
                            swBitmap?.recycle()
                            hwBitmap?.recycle()
                            screenshot.hardwareBuffer.close()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        Log.w(TAG, "takeScreenshot failed with code $errorCode")
                        onResult(listOf(true, false, false))
                    }
                }
            )
        } catch (e: Exception) {
            Log.w(TAG, "takeScreenshot threw", e)
            onResult(listOf(true, false, false))
        }
    }

    private fun isPointGreen(bmp: Bitmap, cx: Float, cy: Float): Boolean {
        // Sample background corners around the day card (avoiding center white/dark text)
        val offsets = listOf(
            Pair(-55, -45),
            Pair(55, -45),
            Pair(-55, 45),
            Pair(55, 45)
        )
        var greenHits = 0
        for ((dx, dy) in offsets) {
            val px = (cx.toInt() + dx).coerceIn(0, bmp.width - 1)
            val py = (cy.toInt() + dy).coerceIn(0, bmp.height - 1)
            val color = bmp.getPixel(px, py)
            val r = Color.red(color)
            val g = Color.green(color)
            val b = Color.blue(color)
            if (g > r + 25 && g > b + 10 && g > 90) {
                greenHits++
            }
        }
        return greenHits >= 2
    }

    private fun dayCardPoints(): List<Pair<Float, Float>> {
        val metrics = resources.displayMetrics
        val sx = metrics.widthPixels / 1080f
        val sy = metrics.heightPixels / 2400f
        fun pt(key: String, defX: Float, defY: Float): Pair<Float, Float> {
            val saved = calibration.getPoint(key)
            return Pair(saved?.x ?: (defX * sx), saved?.y ?: (defY * sy))
        }
        return listOf(
            pt(CalibrationStore.KEY_DAY_CARD_1, 210f, 554f),
            pt(CalibrationStore.KEY_DAY_CARD_2, 540f, 554f),
            pt(CalibrationStore.KEY_DAY_CARD_3, 870f, 554f)
        )
    }

    /**
     * Dynamic UI Tracker ("vitamin tracer"): locates the 3 day cards live in the current
     * accessibility tree by their day-of-month number, so even if the booking page was
     * scrolled up/down, every tap & green-pixel check hits the exact live card position!
     * Falls back to calibrated points only for any card not exposed in the node tree.
     */
    private fun resolveDynamicDayCardPoints(expectedDom: List<Int>): List<Pair<Float, Float>> {
        val fallback = dayCardPoints()
        val analysis = analyzeCurrentScreen()
        val metrics = resources.displayMetrics
        val maxY = (metrics.heightPixels * 0.75f).toInt()
        return expectedDom.mapIndexed { idx, dom ->
            val domStr = dom.toString()
            val paddedDomStr = dom.toString().padStart(2, '0')
            val liveNode = analysis.nodes
                .filter { sn ->
                    val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                    val exactNum = lbl == domStr || lbl == paddedDomStr ||
                        lbl.lines().any { it.trim() == domStr || it.trim() == paddedDomStr }
                    exactNum &&
                        sn.bounds.top in 80..maxY &&
                        sn.bounds.width() in 20..460 &&
                        sn.bounds.height() in 20..360
                }
                .minByOrNull { it.area }
            if (liveNode != null) {
                val p = Pair(liveNode.bounds.exactCenterX(), liveNode.bounds.exactCenterY())
                Log.d(TAG, "Dynamic day card #$idx (dom=$dom) tracked live at $p")
                p
            } else {
                fallback[idx]
            }
        }
    }

    /**
     * Dynamic UI Tracker: locates the Restaurant dropdown selector live on screen,
     * falling back to calibrated coordinates only if not found in the node tree.
     */
    private fun resolveDynamicRestaurantDropdownPoint(analysis: ScreenAnalysis): Pair<Float, Float> {
        val metrics = resources.displayMetrics
        val saved = calibration.getPoint(CalibrationStore.KEY_RESTAURANT_DROPDOWN)
        val fallback = Pair(
            saved?.x ?: (540f * metrics.widthPixels / 1080f),
            saved?.y ?: (860f * metrics.heightPixels / 2400f)
        )
        val dropdownHints = listOf(
            "اختر مطعم", "اختر مطعماً", "اختر مطعما", "اختر المطعم",
            "Choose a restaurant", "Choose restaurant",
            "Select a restaurant", "Select restaurant",
            "Choisir un restaurant", "Sélectionner un restaurant"
        )
        val headerLabels = listOf("المطعم", "مطعم", "Restaurant", "الوجبة", "Repas", "Meal")
        val cached = calibration.cachedRestaurantsOrdered
        val maxY = (metrics.heightPixels * 0.80f).toInt()

        // 1. Prefer placeholder ("اختر مطعم") or a currently-selected cached restaurant inside the form
        val liveNode = analysis.nodes
            .filter { sn ->
                val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                if (lbl.isBlank() || headerLabels.any { h -> lbl.equals(h, ignoreCase = true) }) return@filter false
                if (sn.bounds.top < 120 || sn.bounds.bottom > maxY) return@filter false
                if (sn.bounds.width() < 100 || sn.bounds.height() !in 32..280) return@filter false
                val matchesPlaceholder = dropdownHints.any { h -> lbl.contains(h, ignoreCase = true) }
                val matchesSelectedRest = cached.any { r -> r.isNotBlank() && BookingPlanner.restaurantsMatch(lbl, r) }
                matchesPlaceholder || matchesSelectedRest
            }
            .minByOrNull { it.area }

        if (liveNode != null) {
            val p = Pair(liveNode.bounds.exactCenterX(), liveNode.bounds.exactCenterY())
            val lbl = liveNode.rawText.ifBlank { liveNode.contentDesc }.trim()
            Log.d(TAG, "Dynamic restaurant dropdown tracked live at $p (source=placeholder/selected, label='$lbl')")
            MelloLogger.i("Booking", "Restaurant dropdown resolved via placeholder/selected at (${p.first.toInt()}, ${p.second.toInt()}) label='$lbl'")
            return p
        }

        // 2. Structural fallback: locate the "المطعم" / "Restaurant" section header and the wide clickable box directly below it
        val restHeaderLabels = listOf("المطعم", "مطعم", "Restaurant")
        val header = analysis.nodes
            .filter { sn ->
                val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                restHeaderLabels.any { h -> lbl.equals(h, ignoreCase = true) } &&
                    sn.bounds.top in 120..maxY &&
                    sn.bounds.height() in 20..130
            }
            .minByOrNull { it.area }

        if (header != null) {
            val minBoxWidth = (metrics.widthPixels * 0.55f).toInt()
            val topMin = header.bounds.bottom - 10
            val topMax = header.bounds.bottom + 240
            val belowBox = analysis.nodes
                .filter { sn ->
                    sn.isClickable &&
                        sn.bounds.width() >= minBoxWidth &&
                        sn.bounds.height() in 55..260 &&
                        sn.bounds.top in topMin..topMax
                }
                .minByOrNull { it.bounds.top }

            if (belowBox != null) {
                val p = Pair(belowBox.bounds.exactCenterX(), belowBox.bounds.exactCenterY())
                Log.d(TAG, "Dynamic restaurant dropdown tracked live at $p (source=below_header)")
                MelloLogger.i("Booking", "Restaurant dropdown resolved via below_header at (${p.first.toInt()}, ${p.second.toInt()})")
                return p
            }
        }

        Log.d(TAG, "Restaurant dropdown using fallback coordinate (${fallback.first.toInt()}, ${fallback.second.toInt()})")
        MelloLogger.i("Booking", "Restaurant dropdown resolved via fallback at (${fallback.first.toInt()}, ${fallback.second.toInt()})")
        return fallback
    }

    /**
     * Dynamic UI Tracker: locates the target Meal button live on screen.
     */
    private fun resolveDynamicMealPoint(analysis: ScreenAnalysis, meal: MealKind): Pair<Float, Float> {
        val metrics = resources.displayMetrics
        val sx = metrics.widthPixels / 1080f
        val sy = metrics.heightPixels / 2400f
        val (mealKey, defMx, defMy) = when (meal) {
            MealKind.BREAKFAST -> Triple(CalibrationStore.KEY_MEAL_BREAKFAST, 890f, 1218f)
            MealKind.LUNCH -> Triple(CalibrationStore.KEY_MEAL_LUNCH, 540f, 1218f)
            MealKind.DINNER -> Triple(CalibrationStore.KEY_MEAL_DINNER, 186f, 1218f)
        }
        val savedMeal = calibration.getPoint(mealKey)
        val fallback = Pair(savedMeal?.x ?: (defMx * sx), savedMeal?.y ?: (defMy * sy))

        val liveNode = ProgresScreenIntelligence.findBestTargetNode(
            analysis = analysis,
            targets = meal.texts,
            screenHeight = metrics.heightPixels
        )
        return if (liveNode != null && liveNode.bounds.width() in 30..700 && liveNode.bounds.height() in 24..340) {
            val p = Pair(liveNode.bounds.exactCenterX(), liveNode.bounds.exactCenterY())
            Log.d(TAG, "Dynamic meal button (${meal.code}) tracked live at $p")
            p
        } else {
            fallback
        }
    }

    /**
     * Dynamic UI Tracker: locates the Confirm / Book CTA button live on screen.
     */
    private fun resolveDynamicConfirmPoint(analysis: ScreenAnalysis): Pair<Float, Float> {
        val metrics = resources.displayMetrics
        val savedConfirm = calibration.getPoint(CalibrationStore.KEY_CONFIRM_BUTTON)
        val fallback = Pair(
            savedConfirm?.x ?: (540f * metrics.widthPixels / 1080f),
            savedConfirm?.y ?: (1524f * metrics.heightPixels / 2400f)
        )
        val liveNode = analysis.nodes
            .filter { sn ->
                val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                if (lbl.isBlank()) return@filter false
                // Never confuse with "عرض حجوزاتي" (My Bookings)
                if (lbl.contains("حجوزاتي") || lbl.contains("réservations", ignoreCase = true) || lbl.contains("bookings", ignoreCase = true)) {
                    return@filter false
                }
                val isConfirmText = Constants.CONFIRM_TEXTS.any { c -> lbl.equals(c, ignoreCase = true) || lbl.contains(c, ignoreCase = true) }
                isConfirmText && sn.bounds.width() in 80..1020 && sn.bounds.height() in 35..260
            }
            .minByOrNull { it.area }

        return if (liveNode != null) {
            val p = Pair(liveNode.bounds.exactCenterX(), liveNode.bounds.exactCenterY())
            Log.d(TAG, "Dynamic confirm button tracked live at $p")
            p
        } else {
            fallback
        }
    }

    /**
     * Smart human-like booking planner execution:
     * 1. Queries BookingPlanner for today+1..today+3 excluding disabled & already-booked meals.
     * 2. Groups batches by (meal, restaurant).
     * 3. For each batch: visually verifies green day cards, selects & verifies restaurant,
     *    selects meal, confirms, and logs confirmed dates to Room.
     */
    private fun enterTemporaryDnd() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) return
        if (previousInterruptionFilter == null) {
            previousInterruptionFilter = nm.currentInterruptionFilter
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
            Log.d(TAG, "Entered temporary DND (was $previousInterruptionFilter)")
        }
    }

    private fun restoreDnd() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val prev = previousInterruptionFilter ?: return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.isNotificationPolicyAccessGranted) {
            nm.setInterruptionFilter(prev)
            Log.d(TAG, "Restored DND interruption filter to $prev")
        }
        previousInterruptionFilter = null
    }

    private fun executeSequentialMealBatchLoop(root: AccessibilityNodeInfo) {
        queuedMismatches.clear()
        enterTemporaryDnd()
        markProgress()

        val singleOverride = activeSessionToken?.singleBatchOverride
        if (singleOverride != null) {
            val plan = listOf(singleOverride)
            lastBookedPlan = plan
            initialBookedPlan = plan
            currentBatchIndex = 0
            sessionPhase = SessionPhase.EXECUTING_BATCHES
            reconcileRetriesLeft = 2
            pageRefreshRetriesLeft = 3
            val expectedGen = stepGeneration
            scope.launch(Dispatchers.IO) {
                previousMirroredTickets = database.mealDao().getMirroredTicketsSync()
                handler.post {
                    if (activeSessionToken != null && stepGeneration == expectedGen) {
                        runSmartBatch(plan, 0)
                    }
                }
            }
            return
        }

        sessionPhase = SessionPhase.INITIAL_RESERVATION_CHECK
        // Source-of-truth check: read PROGRES "عرض حجوزاتي" FIRST before deciding what needs booking
        val metrics = resources.displayMetrics
        val savedMb = calibration.getPoint(CalibrationStore.KEY_MY_BOOKINGS)
        val mbx = savedMb?.x ?: (540f * metrics.widthPixels / 1080f)
        val mby = savedMb?.y ?: (1750f * metrics.heightPixels / 2400f)
        val savedExit = calibration.getPoint(CalibrationStore.KEY_EXIT_RESERVATIONS)
        val ex = savedExit?.x ?: (92f * metrics.widthPixels / 1080f)
        val ey = savedExit?.y ?: (132f * metrics.heightPixels / 2400f)

        showHud(
            "التحقق من حجوزاتي أولاً لمعرفة الوجبات الناقصة...",
            "Checking My Reservations first to see what is missing...",
            "Vérification de Mes réservations d'abord..."
        )
        openMyBookingsSafely(mbx, mby) { opened ->
            if (!opened) {
                if (!isProgresInForeground()) {
                    recoverAndResumeProgres("initial_my_bookings_closed")
                    return@openMyBookingsSafely
                }
                // Fallback to Room-based plan if My Bookings didn't open
                val expectedGen = stepGeneration
                val respectWorker = !(activeSessionToken?.bookAllAvailableDays ?: false)
                scope.launch {
                    previousMirroredTickets = database.mealDao().getMirroredTicketsSync()
                    val plan = BookingPlanner.buildBookingPlan(applicationContext, respectWorkerOwnership = respectWorker)
                    handler.post {
                        if (activeSessionToken == null || stepGeneration != expectedGen) return@post
                        if (plan.isEmpty()) {
                            BookingPlanner.clearPendingTodo(applicationContext)
                            prefs.clearCarryOver()
                            prefs.resetDailyRetryAndReminder()
                            val (title, body) = buildAlreadyBookedMessage()
                            finishSession(true, body, customTitle = title)
                        } else {
                            lastBookedPlan = plan
                            initialBookedPlan = plan
                            currentBatchIndex = 0
                            sessionPhase = SessionPhase.EXECUTING_BATCHES
                            reconcileRetriesLeft = 2
                            pageRefreshRetriesLeft = 3
                            runSmartBatch(plan, 0)
                        }
                    }
                }
                return@openMyBookingsSafely
            }

            scrollAndCollectAllBookings { liveTickets ->
                val expectedGen = stepGeneration
                val respectWorker = !(activeSessionToken?.bookAllAvailableDays ?: false)
                Log.i(TAG, "MY_BOOKINGS check complete: liveTickets=${liveTickets.size}, respectWorker=$respectWorker")
                MelloLogger.i("Prev", "MY_BOOKINGS check complete: liveTickets=${liveTickets.size}, respectWorker=$respectWorker")
                liveTickets.forEachIndexed { idx, t ->
                    Log.i(TAG, "  liveTicket[$idx]: date='${t.targetDate}' meal='${t.mealType}' rest='${t.restaurant}'")
                }
                scope.launch {
                    val prevTickets = database.mealDao().getMirroredTicketsSync()
                    previousMirroredTickets = prevTickets
                    if (liveTickets.isNotEmpty()) {
                        database.mealDao().replaceMirroredTickets(liveTickets)
                    }
                    detectAndNotifyMismatches(prevTickets, liveTickets, emptyList())
                    val plan = BookingPlanner.buildBookingPlanFromTickets(
                        applicationContext,
                        liveTickets,
                        respectWorkerOwnership = respectWorker
                    )
                    Log.i(TAG, "Planned ${plan.size} batch(es) from ${liveTickets.size} live ticket(s)")
                    MelloLogger.i("Prev", "Planned ${plan.size} batch(es) from ${liveTickets.size} live ticket(s)")
                    plan.forEachIndexed { idx, b ->
                        val bMsg = "  batch[$idx]: meal=${b.meal.code} rest='${b.restaurant}' dates=${b.targetDatesIso}"
                        Log.i(TAG, bMsg)
                        MelloLogger.i("Prev", bMsg)
                    }
                    handler.post {
                        if (activeSessionToken == null || stepGeneration != expectedGen) return@post
                        exitMyBookingsSafely(ex, ey) {
                            if (plan.isEmpty()) {
                                BookingPlanner.clearPendingTodo(applicationContext)
                                prefs.clearCarryOver()
                                prefs.resetDailyRetryAndReminder()
                                val (title, body) = buildAlreadyBookedMessage()
                                finishSession(true, body, customTitle = title)
                            } else {
                                Log.d(TAG, "Live-verified booking plan built: ${plan.size} batch(es)")
                                lastBookedPlan = plan
                                initialBookedPlan = plan
                                currentBatchIndex = 0
                                sessionPhase = SessionPhase.EXECUTING_BATCHES
                                reconcileRetriesLeft = 2
                                pageRefreshRetriesLeft = 3
                                runSmartBatch(plan, 0)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun ensureOnBookingPage(
        allowBackRetry: Boolean = true,
        loadingPollsLeft: Int = 4,
        onReady: (Boolean) -> Unit
    ) {
        dismissPopupIfPresent {
            val analysis = analyzeCurrentScreen()
            when (analysis.screen) {
                ProgresScreen.BOOKING_PAGE -> {
                    if (analysis.isRestaurantPickerOpen) {
                        closeOpenList { onReady(detectCurrentScreen() == ProgresScreen.BOOKING_PAGE) }
                    } else {
                        onReady(true)
                    }
                }
                ProgresScreen.NOT_IN_PROGRES -> {
                    // Self-heal: reopen PROGRES and resume instead of failing!
                    recoverAndResumeProgres("ensure_booking_page_not_in_progres")
                }
                ProgresScreen.LOADING -> {
                    if (loadingPollsLeft > 0) {
                        showHud(
                            "انتظار تحميل صفحة الحجز...",
                            "Waiting for Booking page to render...",
                            "Chargement de la page de réservation..."
                        )
                        postStep(900L) {
                            ensureOnBookingPage(allowBackRetry, loadingPollsLeft - 1, onReady)
                        }
                    } else {
                        onReady(detectCurrentScreen() == ProgresScreen.BOOKING_PAGE)
                    }
                }
                ProgresScreen.MY_BOOKINGS -> {
                    val metrics = resources.displayMetrics
                    val savedExit = calibration.getPoint(CalibrationStore.KEY_EXIT_RESERVATIONS)
                    val ex = savedExit?.x ?: (92f * metrics.widthPixels / 1080f)
                    val ey = savedExit?.y ?: (132f * metrics.heightPixels / 2400f)
                    exitMyBookingsSafely(ex, ey) {
                        postStep(800L) {
                            ensureOnBookingPage(allowBackRetry = false, loadingPollsLeft = 2, onReady = onReady)
                        }
                    }
                }
                ProgresScreen.SERVICES_MENU -> {
                    val bestMeals = ProgresScreenIntelligence.findBestTargetNode(
                        analysis = analysis,
                        targets = Constants.MEALS_CARD_TEXTS,
                        screenHeight = resources.displayMetrics.heightPixels
                    )
                    if (bestMeals != null) {
                        clickNodeOrParent(bestMeals.node)
                        if (bestMeals.bounds.width() > 0 && bestMeals.bounds.height() > 0) {
                            clickAt(bestMeals.bounds.exactCenterX(), bestMeals.bounds.exactCenterY())
                        }
                    } else {
                        tapPointOrDefault(CalibrationStore.KEY_MEALS_CARD, 270f, 670f)
                    }
                    postStep(1500L) {
                        ensureOnBookingPage(allowBackRetry = false, loadingPollsLeft = 3, onReady = onReady)
                    }
                }
                ProgresScreen.PORTAL_HOME,
                ProgresScreen.OTHER_TAB,
                ProgresScreen.APP_LOCKED,
                ProgresScreen.LOGIN,
                ProgresScreen.TWO_FA_CODE,
                ProgresScreen.TWO_FA -> {
                    // Hand control back to sessionWatchRunnable's navigator to walk back into BOOKING_PAGE!
                    Log.w(TAG, "ensureOnBookingPage saw ${analysis.screen}; handing back to navigator to re-enter")
                    stepGeneration++
                    isExecutingBookingLoop = false
                    markProgress()
                }
                ProgresScreen.UNKNOWN -> {
                    if (allowBackRetry) {
                        performGlobalAction(GLOBAL_ACTION_BACK)
                        postStep(1000L) {
                            ensureOnBookingPage(allowBackRetry = false, loadingPollsLeft = 2, onReady = onReady)
                        }
                    } else {
                        onReady(false)
                    }
                }
            }
        }
    }

    private fun runSmartBatch(plan: List<BookingBatch>, index: Int) {
        lastBookedPlan = plan
        if (index >= plan.size) {
            sessionPhase = SessionPhase.FINAL_VERIFICATION
            currentBatchIndex = plan.size
            BookingPlanner.clearPendingTodo(applicationContext)
            readAndMirrorBookings()
            return
        }

        sessionPhase = SessionPhase.EXECUTING_BATCHES
        currentBatchIndex = index
        markProgress()

        ensureOnBookingPage { onPage ->
            if (!onPage) {
                if (!isProgresInForeground()) {
                    recoverAndResumeProgres("batch_lost_foreground")
                    return@ensureOnBookingPage
                }
                Log.w(TAG, "Lost BOOKING_PAGE before batch ${index + 1}, triggering self-heal navigation")
                recoverAndResumeProgres("batch_off_booking_page")
                return@ensureOnBookingPage
            }
            executeSmartBatchOnPage(plan, index)
        }
    }

    private fun executeSmartBatchOnPage(
        plan: List<BookingBatch>,
        index: Int,
        fillRetryLeft: Int = 1,
        forceRestaurantReselect: Boolean = false
    ) {
        val batch = plan[index]
        val expectedDom = (1..3).map { offset ->
            Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }.get(Calendar.DAY_OF_MONTH)
        }
        val points = resolveDynamicDayCardPoints(expectedDom)
        val wantSelected = expectedDom.map { dom -> dom in batch.dayNumbers }

        // Step 1: Visually read which day cards are currently green, and toggle only what differs
        showHud(
            "فحص الأيام المحددة بالأخضر (الدفعة ${index + 1}/${plan.size})...",
            "Checking selected green days (batch ${index + 1}/${plan.size})...",
            "Vérification des jours verts (lot ${index + 1}/${plan.size})..."
        )
        readDayCardGreenStates(points) { currentGreen ->
            val tapsNeeded = mutableListOf<Pair<Float, Float>>()
            for (i in 0 until 3) {
                if (currentGreen[i] != wantSelected[i]) {
                    tapsNeeded.add(points[i])
                }
            }
            performSequentialTaps(tapsNeeded, 0) {
                // Step 2: Wait 2s and re-verify green day cards actually changed to match batch
                postStep(BOOKING_STEP_DELAY) {
                    val freshPoints = resolveDynamicDayCardPoints(expectedDom)
                    readDayCardGreenStates(freshPoints) { verifiedGreen ->
                        val fixTaps = mutableListOf<Pair<Float, Float>>()
                        for (i in 0 until 3) {
                            if (verifiedGreen[i] != wantSelected[i]) {
                                fixTaps.add(freshPoints[i])
                            }
                        }
                        performSequentialTaps(fixTaps, 0) {
                            // Step 3: Wait 2s before opening Restaurant dropdown
                            postStep(BOOKING_STEP_DELAY) {
                                selectBatchRestaurant(batch, forceReselect = forceRestaurantReselect) { restaurantOk ->
                                    if (!restaurantOk) {
                                        if (!isProgresInForeground()) {
                                            recoverAndResumeProgres("restaurant_select_closed")
                                            return@selectBatchRestaurant
                                        }
                                        if (pageRefreshRetriesLeft > 0) {
                                            pageRefreshRetriesLeft--
                                            showHud(
                                                "قائمة المطاعم لم تتحمل — تحديث صفحة الإطعام وإعادة المحاولة...",
                                                "Restaurant list failed (No data) — refreshing page...",
                                                "Liste vide — actualisation de la page..."
                                            )
                                            refreshBookingPage { refreshed ->
                                                if (refreshed) {
                                                    runSmartBatch(plan, index)
                                                } else if (!isProgresInForeground()) {
                                                    recoverAndResumeProgres("refresh_booking_closed")
                                                } else {
                                                    handleNetworkOrListFailure(batch)
                                                }
                                            }
                                        } else {
                                            handleNetworkOrListFailure(batch)
                                        }
                                        return@selectBatchRestaurant
                                    }
                                    // Step 4: Wait 2s then Select Meal & Confirm
                                    postStep(BOOKING_STEP_DELAY) {
                                        selectMealAndConfirm(batch) { hadMissingFieldsError ->
                                            if (hadMissingFieldsError && fillRetryLeft > 0) {
                                                showHud(
                                                    "يرجى ملء جميع الحقول — إعادة التحديد...",
                                                    "Missing field error — re-selecting day, restaurant & meal...",
                                                    "Champs manquants — nouvelle sélection..."
                                                )
                                                postStep(1000L) {
                                                    executeSmartBatchOnPage(plan, index, fillRetryLeft - 1, forceRestaurantReselect = true)
                                                }
                                            } else {
                                                // Mark this batch completed BEFORE waiting so a close right now never repeats it!
                                                bookingPageReopenAttempts = 0
                                                currentBatchIndex = index + 1
                                                if (currentBatchIndex >= plan.size) {
                                                    sessionPhase = SessionPhase.FINAL_VERIFICATION
                                                }
                                                postStep(BOOKING_STEP_DELAY) {
                                                    runSmartBatch(plan, index + 1)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun performSequentialTaps(taps: List<Pair<Float, Float>>, idx: Int, onDone: () -> Unit) {
        if (idx >= taps.size) {
            onDone()
            return
        }
        val (x, y) = taps[idx]
        clickAt(x, y) {
            postStep(BOOKING_STEP_DELAY) {
                performSequentialTaps(taps, idx + 1, onDone)
            }
        }
    }

    private fun selectBatchRestaurant(
        batch: BookingBatch,
        forceReselect: Boolean = false,
        onDone: (Boolean) -> Unit
    ) {
        if (batch.restaurant.isBlank()) {
            onDone(true)
            return
        }
        val curAnalysis = analyzeCurrentScreen()
        val metrics = resources.displayMetrics
        val maxFormY = (metrics.heightPixels * 0.80f).toInt()
        val alreadySelectedNode = if (!forceReselect) {
            curAnalysis.nodes.firstOrNull { sn ->
                val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                sn.bounds.top >= 120 && sn.bounds.bottom <= maxFormY &&
                    sn.bounds.width() >= 100 && sn.bounds.height() in 32..280 &&
                    BookingPlanner.restaurantsMatch(lbl, batch.restaurant)
            }
        } else null
        if (alreadySelectedNode != null) {
            val matchedLbl = alreadySelectedNode.rawText.ifBlank { alreadySelectedNode.contentDesc }.trim()
            Log.d(TAG, "Restaurant '${batch.restaurant}' is already selected (node='$matchedLbl')")
            MelloLogger.i("Booking", "Restaurant '${batch.restaurant}' already selected (node='$matchedLbl')")
            onDone(true)
            return
        }
        val (rx, ry) = resolveDynamicRestaurantDropdownPoint(curAnalysis)
        MelloLogger.i("Booking", "Selecting restaurant '${batch.restaurant}' (force=$forceReselect) at (${rx.toInt()}, ${ry.toInt()})")

        openRestaurantListWithRetry(rx, ry, maxAttempts = 3) { hasItems ->
            if (!hasItems) {
                onDone(false)
                return@openRestaurantListWithRetry
            }
            findAndClickRestaurantInList(batch.restaurant, scrollsLeft = 5) { found ->
                if (!found) {
                    closeOpenList { onDone(false) }
                } else {
                    // Wait patiently for the dropdown to close and confirm the restaurant is selected
                    verifyRestaurantSelected(batch.restaurant, checksLeft = 5) {
                        showHud(
                            "تم اختيار المطعم بنجاح! الانتقال لاختيار الوجبة...",
                            "Successfully selected restaurant! Moving to next step...",
                            "Restaurant sélectionné avec succès ! Étape suivante..."
                        )
                        postStep(600L) { onDone(true) }
                    }
                }
            }
        }
    }

    private fun verifyRestaurantSelected(targetRestaurant: String, checksLeft: Int, onDone: () -> Unit) {
        val analysis = analyzeCurrentScreen()
        if (analysis.screen == ProgresScreen.BOOKING_PAGE &&
            !analysis.isRestaurantPickerOpen &&
            analysis.allLines.any { BookingPlanner.restaurantsMatch(it, targetRestaurant) }
        ) {
            MelloLogger.i("Booking", "Verified restaurant '$targetRestaurant' selected")
            onDone()
            return
        }
        if (checksLeft <= 0) {
            MelloLogger.w("Booking", "Timed out verifying restaurant '$targetRestaurant' selected after dropdown close")
            onDone()
            return
        }
        postStep(450L) {
            verifyRestaurantSelected(targetRestaurant, checksLeft - 1, onDone)
        }
    }

    private fun findAndClickRestaurantInList(
        targetRestaurant: String,
        scrollsLeft: Int,
        lastListSnapshot: List<String> = emptyList(),
        onDone: (Boolean) -> Unit
    ) {
        showHud(
            "البحث عن المطعم: $targetRestaurant...",
            "Searching for: $targetRestaurant...",
            "Recherche de : $targetRestaurant..."
        )
        val analysis = analyzeCurrentScreen()
        val metrics = resources.displayMetrics

        // 1. Search ALL exposed nodes using strict normalized + number-token matching (never raw contains())
        val normTarget = BookingPlanner.normalizeRestaurantName(targetRestaurant)
        val match = analysis.nodes
            .filter { sn ->
                if (sn.bounds.width() <= 8 || sn.bounds.height() <= 8) return@filter false
                val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                lbl.length > 2 && BookingPlanner.restaurantsMatch(lbl, targetRestaurant)
            }
            .minByOrNull { sn ->
                val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                val exact = BookingPlanner.normalizeRestaurantName(lbl) == normTarget
                var score = sn.area / 100L
                if (exact) score -= 50_000L
                if (sn.isClickable) score -= 15_000L
                score
            }
        if (match != null) {
            val clickedLabel = match.rawText.ifBlank { match.contentDesc }.trim()
            if (match.bounds.width() > 20 && match.bounds.height() in 20..320 &&
                match.bounds.exactCenterY() in 60f..(metrics.heightPixels - 60f)
            ) {
                Log.d(TAG, "Tapping restaurant item physically at (${match.bounds.exactCenterX()}, ${match.bounds.exactCenterY()}): $clickedLabel")
                MelloLogger.i("Booking", "Tapping restaurant item '$clickedLabel' physically at (${match.bounds.exactCenterX().toInt()}, ${match.bounds.exactCenterY().toInt()})")
                clickAt(match.bounds.exactCenterX(), match.bounds.exactCenterY()) {
                    postStep(600L) { onDone(true) }
                }
            } else {
                clickNodeOrParent(match.node)
                Log.d(TAG, "Clicked restaurant node via accessibility: $clickedLabel")
                MelloLogger.i("Booking", "Clicked restaurant node '$clickedLabel' via accessibility")
                postStep(500L) { onDone(true) }
            }
            return
        }

        // Guard: NEVER swipe if the dropdown is no longer open (would scroll the underlying Booking page!)
        if (!analysis.isRestaurantPickerOpen) {
            Log.w(TAG, "Restaurant picker is no longer open; aborting scroll so booking page is never shifted")
            onDone(false)
            return
        }

        // Guard: if the list didn't change after the previous scroll, we hit the bottom — STOP immediately!
        val currentLines = analysis.allLines
        if (lastListSnapshot.isNotEmpty() && currentLines == lastListSnapshot) {
            Log.w(TAG, "Restaurant list reached bottom (unchanged); stopping scroll to avoid shifting background page")
            onDone(false)
            return
        }

        if (scrollsLeft <= 0) {
            Log.w(TAG, "Could not find restaurant '$targetRestaurant' after scrolling")
            onDone(false)
            return
        }

        // 2. Prefer ACTION_SCROLL_FORWARD on the popup's own scrollable container (can NEVER move the page behind it!)
        val scrollablePopup = analysis.nodes
            .filter { sn ->
                sn.node.isScrollable &&
                    sn.bounds.height() in 160..(metrics.heightPixels - 120) &&
                    sn.bounds.width() > 160
            }
            .minByOrNull { it.area }

        if (scrollablePopup != null && scrollablePopup.node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
            Log.d(TAG, "Scrolled restaurant popup via ACTION_SCROLL_FORWARD (left=${scrollsLeft - 1})")
            postStep(700L) {
                findAndClickRestaurantInList(targetRestaurant, scrollsLeft - 1, currentLines, onDone)
            }
            return
        }

        // 3. Fallback: swipe strictly INSIDE the detected popup/restaurant-item bounds (never blind full-screen swipe!)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val itemNodes = analysis.nodes.filter { sn ->
                val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                (lbl.contains("الإقامة") || lbl.contains("الاقامة") || lbl.contains("المطعم") ||
                    lbl.contains("مطعم") || lbl.contains("Résidence", ignoreCase = true) ||
                    lbl.contains("Restaurant", ignoreCase = true)) &&
                    sn.bounds.height() in 30..260 && sn.bounds.top > 120
            }
            val topBound = itemNodes.minOfOrNull { it.bounds.top }?.toFloat() ?: (metrics.heightPixels * 0.38f)
            val bottomBound = itemNodes.maxOfOrNull { it.bounds.bottom }?.toFloat() ?: (metrics.heightPixels * 0.62f)
            if (bottomBound - topBound < 120f) {
                Log.w(TAG, "Restaurant list bounds too small to scroll safely; stopping")
                onDone(false)
                return
            }
            val cx = metrics.widthPixels * 0.5f
            val startY = topBound + (bottomBound - topBound) * 0.80f
            val endY = topBound + (bottomBound - topBound) * 0.25f
            val path = Path().apply {
                moveTo(cx, startY)
                lineTo(cx, endY)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 380L))
                .build()
            dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    postStep(750L) {
                        findAndClickRestaurantInList(targetRestaurant, scrollsLeft - 1, currentLines, onDone)
                    }
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    onDone(false)
                }
            }, null)
        } else {
            onDone(false)
        }
    }

    private fun selectMealAndConfirm(batch: BookingBatch, onResult: (hadMissingFieldsError: Boolean) -> Unit) {
        val mealAnalysis = analyzeCurrentScreen()
        val (mx, my) = resolveDynamicMealPoint(mealAnalysis, batch.meal)

        showHud(
            "تحديد الوجبة (${batch.meal.arText})...",
            "Selecting meal (${batch.meal.code})...",
            "Sélection du repas (${batch.meal.code})..."
        )
        clickAt(mx, my) {
            postStep(BOOKING_STEP_DELAY) {
                if (!isProgresInForeground()) {
                    recoverAndResumeProgres("before_confirm_closed")
                    return@postStep
                }
                val confirmAnalysis = analyzeCurrentScreen()
                val (cx, cy) = resolveDynamicConfirmPoint(confirmAnalysis)
                showHud(
                    "تأكيد الحجز...",
                    "Confirming reservation...",
                    "Confirmation de la réservation..."
                )
                // Tap Confirm ONCE (never retry Confirm blindly 3 times)
                clickAt(cx, cy) {
                    postStep(2500L) {
                        val analysis = analyzeCurrentScreen()
                        val hadMissingFieldsError = analysis.popupKind == ProgresPopupKind.MISSING_FIELDS
                        val hasPopupNow = analysis.popupKind != ProgresPopupKind.NONE ||
                            analysis.screen == ProgresScreen.UNKNOWN ||
                            hasPopupOkButton(analysis)
                        if (hasPopupNow) {
                            dismissPopupIfPresent {
                                onResult(hadMissingFieldsError)
                            }
                        } else {
                            // Network response & OK popup can take ~3-3.5s on slower connections; check once more
                            postStep(1200L) {
                                val delayed = analyzeCurrentScreen()
                                val delayedMissing = hadMissingFieldsError || delayed.popupKind == ProgresPopupKind.MISSING_FIELDS
                                dismissPopupIfPresent {
                                    onResult(delayedMissing)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Exits BOOKING_PAGE back to SERVICES_MENU and re-enters "الإطعام" so PROGRES
     * re-fetches the restaurant list when it showed "No data found".
     */
    private fun refreshBookingPage(onDone: (Boolean) -> Unit) {
        performGlobalAction(GLOBAL_ACTION_BACK)
        postStep(1500L) {
            val screen = detectCurrentScreen()
            if (screen == ProgresScreen.BOOKING_PAGE) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                postStep(1500L) {
                    reenterBookingFromServicesMenu(onDone)
                }
            } else {
                reenterBookingFromServicesMenu(onDone)
            }
        }
    }

    private fun reenterBookingFromServicesMenu(onDone: (Boolean) -> Unit) {
        val analysis = analyzeCurrentScreen()
        if (analysis.screen == ProgresScreen.SERVICES_MENU) {
            val bestMeals = ProgresScreenIntelligence.findBestTargetNode(
                analysis = analysis,
                targets = Constants.MEALS_CARD_TEXTS,
                screenHeight = resources.displayMetrics.heightPixels
            )
            if (bestMeals != null) {
                clickNodeOrParent(bestMeals.node)
                if (bestMeals.bounds.width() > 0 && bestMeals.bounds.height() > 0) {
                    clickAt(bestMeals.bounds.exactCenterX(), bestMeals.bounds.exactCenterY())
                }
                postStep(2500L) {
                    onDone(detectCurrentScreen() == ProgresScreen.BOOKING_PAGE)
                }
                return
            }
        }
        ensureOnBookingPage(onReady = onDone)
    }

    private fun handleNetworkOrListFailure(batch: BookingBatch) {
        BookingPlanner.savePendingTodo(applicationContext, "${batch.meal.code}:${batch.targetDatesIso.joinToString(",")}")
        NetworkRetryWorker.enqueueWhenConnected(applicationContext)
        if (!BookingPlanner.hasInternet(applicationContext)) {
            NotificationHelper.showWaitingForInternetSilent(applicationContext, prefs.appLanguage)
        } else if (BookingPlanner.isGettingLate()) {
            NetworkRetryWorker.showEnableInternetAlert(applicationContext, prefs.appLanguage)
        }
        finishSession(false, "تعذر تحميل قائمة المطاعم. تم حفظ مهمة معلقة للمحاولة عند توفر الإنترنت.")
    }

    private fun findPopupOkButton(analysis: ScreenAnalysis): ScannedNode? {
        val okTexts = listOf("OK", "Ok", "حسناً", "حسنا", "موافق", "تم", "إغلاق", "اغلاق", "Fermer", "D'accord")
        return analysis.nodes
            .filter { sn ->
                val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                sn.bounds.width() in 30..900 && sn.bounds.height() in 24..300 &&
                    okTexts.any { ok -> lbl.equals(ok, ignoreCase = true) }
            }
            .minByOrNull { it.area }
    }

    private fun hasPopupOkButton(analysis: ScreenAnalysis): Boolean = findPopupOkButton(analysis) != null

    /**
     * Dismisses any modal popup dialog (e.g. "تم الحجز بنجاح! / حجوزات مؤكدة / OK")
     * via GLOBAL_ACTION_BACK (most reliable for Flutter AlertDialogs) or tapping its OK button.
     */
    private fun dismissPopupIfPresent(retriesLeft: Int = 2, onDone: () -> Unit) {
        val analysis = analyzeCurrentScreen()
        if (analysis.screen == ProgresScreen.NOT_IN_PROGRES && !isProgresInForeground()) {
            onDone()
            return
        }
        // If PROGRES asks "هل أنت متأكد أنك تريد الخروج ؟", click Cancel ("إلغاء") so it NEVER exits!
        if (analysis.popupKind == ProgresPopupKind.EXIT_CONFIRM) {
            val cancelBtn = ProgresScreenIntelligence.findBestTargetNode(
                analysis = analysis,
                targets = listOf("إلغاء", "الغاء", "لا", "Cancel", "No", "Annuler", "Non"),
                screenHeight = resources.displayMetrics.heightPixels
            )
            if (cancelBtn != null) {
                if (cancelBtn.bounds.width() > 0 && cancelBtn.bounds.height() > 0) {
                    clickAt(cancelBtn.bounds.exactCenterX(), cancelBtn.bounds.exactCenterY())
                } else {
                    clickNodeOrParent(cancelBtn.node)
                }
                postStep(700L) { onDone() }
                return
            }
        }
        val okBtn = findPopupOkButton(analysis)
        if (okBtn != null) {
            // On first try tap OK physically (or press Back on retry if Flutter dialog ignored tap)
            if (retriesLeft >= 2 && okBtn.bounds.width() > 0 && okBtn.bounds.height() > 0) {
                Log.d(TAG, "Dismissing popup dialog via physical tap on OK button")
                clickAt(okBtn.bounds.exactCenterX(), okBtn.bounds.exactCenterY()) {
                    postStep(850L) {
                        dismissPopupIfPresent(retriesLeft - 1, onDone)
                    }
                }
            } else {
                Log.d(TAG, "Dismissing popup dialog via GLOBAL_ACTION_BACK (retry)")
                performGlobalAction(GLOBAL_ACTION_BACK)
                postStep(850L) {
                    if (retriesLeft > 0) dismissPopupIfPresent(retriesLeft - 1, onDone) else onDone()
                }
            }
            return
        }
        if (analysis.popupKind != ProgresPopupKind.NONE) {
            Log.d(TAG, "Dismissing popup (${analysis.popupKind}) via GLOBAL_ACTION_BACK")
            performGlobalAction(GLOBAL_ACTION_BACK)
            postStep(850L) {
                if (retriesLeft > 0) dismissPopupIfPresent(retriesLeft - 1, onDone) else onDone()
            }
            return
        }
        onDone()
    }

    /**
     * Safely opens "عرض حجوزاتي" WITHOUT ever double-tapping into a ticket underneath.
     * Dismisses any blocking OK popup first, checks if already on MY_BOOKINGS, otherwise taps once and polls.
     * If PROGRES was closed, triggers self-healing relaunch instead of failing!
     */
    private fun openMyBookingsSafely(
        mbx: Float,
        mby: Float,
        attempt: Int = 1,
        onOpened: (Boolean) -> Unit
    ) {
        if (activeSessionToken != null && !CalibrationOverlayService.isRecordingActive && !isProgresInForeground()) {
            recoverAndResumeProgres("open_my_bookings_closed")
            return
        }
        dismissPopupIfPresent {
            val analysis = analyzeCurrentScreen()
            if (analysis.screen == ProgresScreen.NOT_IN_PROGRES) {
                if (activeSessionToken != null && !CalibrationOverlayService.isRecordingActive) {
                    recoverAndResumeProgres("open_my_bookings_not_in_progres")
                } else {
                    onOpened(false)
                }
                return@dismissPopupIfPresent
            }
            if (analysis.screen == ProgresScreen.MY_BOOKINGS) {
                postStep(900L) { onOpened(true) }
                return@dismissPopupIfPresent
            }
            showHud(
                "فتح صفحة حجوزاتي للتحقق من التذاكر...",
                "Opening My Bookings to verify tickets...",
                "Ouverture de Mes réservations..."
            )
            // Prefer exact "عرض حجوزاتي" button node if visible, otherwise calibrated coordinate
            val viewBookingsNode = ProgresScreenIntelligence.findBestTargetNode(
                analysis = analysis,
                targets = listOf("عرض حجوزاتي", "Voir mes réservations", "View My Reservations", "View my bookings"),
                preferBottomHalf = true,
                screenHeight = resources.displayMetrics.heightPixels
            )
            val tapX = if (viewBookingsNode != null && viewBookingsNode.bounds.width() > 20) viewBookingsNode.bounds.exactCenterX() else mbx
            val tapY = if (viewBookingsNode != null && viewBookingsNode.bounds.height() > 20) viewBookingsNode.bounds.exactCenterY() else mby
            clickAt(tapX, tapY) {
                waitForMyBookingsScreen(mbx, mby, attempt, pollsLeft = 8, onOpened = onOpened)
            }
        }
    }

    private fun waitForMyBookingsScreen(
        mbx: Float,
        mby: Float,
        attempt: Int,
        pollsLeft: Int,
        onOpened: (Boolean) -> Unit
    ) {
        val analysis = analyzeCurrentScreen()
        if (analysis.screen == ProgresScreen.NOT_IN_PROGRES) {
            if (activeSessionToken != null && !CalibrationOverlayService.isRecordingActive) {
                recoverAndResumeProgres("wait_my_bookings_closed")
            } else {
                onOpened(false)
            }
            return
        }
        if (analysis.screen == ProgresScreen.MY_BOOKINGS) {
            showHud(
                "تم فتح حجوزاتي — قراءة التذاكر...",
                "My Bookings opened — reading tickets...",
                "Mes réservations ouvertes — lecture..."
            )
            postStep(BOOKING_STEP_DELAY) { onOpened(true) }
            return
        }
        if (pollsLeft > 0) {
            postStep(500L) {
                waitForMyBookingsScreen(mbx, mby, attempt, pollsLeft - 1, onOpened)
            }
        } else if (attempt < 2) {
            if (analysis.screen != ProgresScreen.BOOKING_PAGE) {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
            postStep(900L) {
                openMyBookingsSafely(mbx, mby, attempt + 1, onOpened)
            }
        } else {
            onOpened(false)
        }
    }

    /**
     * Scrolls all the way down through My Bookings without tapping any ticket,
     * parsing tickets at each scroll position until the bottom of the list is reached.
     * Self-heals if PROGRES gets closed mid-scroll, and recovers if a ticket detail sheet opened.
     */
    private fun scrollAndCollectAllBookings(
        collectedTickets: LinkedHashMap<String, BookingLog> = linkedMapOf(),
        lastScreenSnapshot: List<String> = emptyList(),
        unchangedCount: Int = 0,
        scrollsLeft: Int = 22,
        carriedDateHeader: String = "",
        loadingWaitsLeft: Int = 6,
        unknownWaitsLeft: Int = 3,
        onDone: (List<BookingLog>) -> Unit
    ) {
        val analysis = analyzeCurrentScreen()
        if (analysis.screen == ProgresScreen.NOT_IN_PROGRES && !isProgresInForeground()) {
            if (activeSessionToken != null && !CalibrationOverlayService.isRecordingActive) {
                Log.w(TAG, "PROGRES closed while reading My Bookings; triggering self-heal relaunch!")
                recoverAndResumeProgres("scrolling_my_bookings_closed")
            } else {
                onDone(collectedTickets.values.toList())
            }
            return
        }
        if (analysis.screen == ProgresScreen.LOADING || (analysis.progressBarCount > 0 && loadingWaitsLeft > 0)) {
            postStep(900L) {
                scrollAndCollectAllBookings(
                    collectedTickets, lastScreenSnapshot, unchangedCount, scrollsLeft, carriedDateHeader,
                    loadingWaitsLeft - 1, unknownWaitsLeft, onDone
                )
            }
            return
        }
        if (analysis.screen == ProgresScreen.UNKNOWN && isProgresInForeground() && unknownWaitsLeft > 0) {
            postStep(700L) {
                scrollAndCollectAllBookings(
                    collectedTickets, lastScreenSnapshot, unchangedCount, scrollsLeft, carriedDateHeader,
                    loadingWaitsLeft, unknownWaitsLeft - 1, onDone
                )
            }
            return
        }
        if (analysis.screen != ProgresScreen.MY_BOOKINGS) {
            Log.w(
                TAG,
                "Left MY_BOOKINGS while scrolling (screen=${analysis.screen}, reason=${analysis.confidenceReason}); " +
                    "collected=${collectedTickets.size}, lines=${analysis.allLines.take(20)}"
            )
            MelloLogger.w(
                "Prev",
                "Left MY_BOOKINGS (screen=${analysis.screen}, reason=${analysis.confidenceReason}), collected=${collectedTickets.size}"
            )
            onDone(collectedTickets.values.toList())
            return
        }
        if (analysis.isTicketDetailSheetOpen) {
            Log.d(TAG, "Ticket detail sheet detected inside MY_BOOKINGS; pressing Back once")
            performGlobalAction(GLOBAL_ACTION_BACK)
            postStep(850L) {
                scrollAndCollectAllBookings(
                    collectedTickets, lastScreenSnapshot, unchangedCount, scrollsLeft, carriedDateHeader,
                    loadingWaitsLeft, unknownWaitsLeft, onDone
                )
            }
            return
        }
        if (analysis.isMyBookingsEmptyState && collectedTickets.isEmpty()) {
            Log.d(TAG, "MY_BOOKINGS explicitly shows empty reservations state (0 tickets)")
            MelloLogger.i("Prev", "MY_BOOKINGS empty state (0 tickets)")
            onDone(emptyList())
            return
        }

        val rawTextLines = collectRawNodeTextLines()
        val currentTexts = if (analysis.allLines.size >= rawTextLines.size) analysis.allLines else rawTextLines
        val (cardTickets, foundCardContainer) = parseTicketsFromScrollViewCards(analysis)
        val (parsedOnPage, nextCarriedDate) = if (foundCardContainer && cardTickets.isNotEmpty()) {
            val lastCardDate = cardTickets.lastOrNull()?.targetDate ?: carriedDateHeader
            cardTickets to lastCardDate
        } else if (!foundCardContainer || currentTexts.any { line -> ticketMealKeywords.any { kw -> line.trim().equals(kw, ignoreCase = true) } }) {
            parseProgresTickets(currentTexts, carriedDateHeader)
        } else {
            emptyList<BookingLog>() to carriedDateHeader
        }

        for (t in parsedOnPage) {
            // Note: PROGRES's UN... string is the student's card ID (shared across all tickets!),
            // so the true unique key for a reservation is ALWAYS normalized (targetDate, mealKind).
            val slotKey = ticketSlotKey(t.targetDate, t.mealType)
            val existing = collectedTickets[slotKey]
            val existingMissingCode = existing?.details?.startsWith("TICKET:|") == true || existing?.details == "TICKET:"
            val newHasCode = !t.details.startsWith("TICKET:|") && t.details != "TICKET:"
            if (existing == null ||
                (existing.restaurant.isBlank() && t.restaurant.isNotBlank()) ||
                (existingMissingCode && newHasCode)
            ) {
                val mergedRest = t.restaurant.ifBlank { existing?.restaurant.orEmpty() }
                collectedTickets[slotKey] = if (mergedRest != t.restaurant) t.copy(restaurant = mergedRest) else t
            }
        }

        val scrollableNodeInfo = analysis.nodes
            .filter { it.isScrollable && it.bounds.height() > 200 }
            .maxByOrNull { it.area }
        val scrollBounds = scrollableNodeInfo?.bounds
        val snapshotTopMin = (scrollBounds?.top ?: 200).coerceAtLeast(200)
        val scrollPositionFingerprint = analysis.nodes
            .filter { sn ->
                sn.bounds.top >= snapshotTopMin &&
                    sn.className.contains("TextView", ignoreCase = true)
            }
            .mapNotNull { sn ->
                val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                val hasRealGlyph = lbl.any { ch -> ch !in '\uE000'..'\uF8FF' && ch.isLetterOrDigit() }
                if (!hasRealGlyph) null else "$lbl@${sn.bounds.top / 35}"
            }
        val effectiveSnapshot = if (scrollPositionFingerprint.isNotEmpty()) scrollPositionFingerprint else currentTexts

        // If the page just opened and no tickets have appeared yet (and it's NOT showing empty state),
        // wait for PROGRES to finish loading the ticket list before concluding or scrolling!
        if (collectedTickets.isEmpty() && !analysis.isMyBookingsEmptyState && loadingWaitsLeft > 0) {
            Log.i(TAG, "MY_BOOKINGS waiting for initial tickets (waitsLeft=$loadingWaitsLeft, cardContainer=$foundCardContainer)")
            showHud(
                "انتظار تحميل التذاكر...",
                "Waiting for tickets to load...",
                "Chargement des tickets..."
            )
            postStep(1000L) {
                scrollAndCollectAllBookings(
                    collectedTickets, effectiveSnapshot, 0, scrollsLeft, nextCarriedDate,
                    loadingWaitsLeft - 1, unknownWaitsLeft, onDone
                )
            }
            return
        }

        val sameAsLast = lastScreenSnapshot.isNotEmpty() && effectiveSnapshot == lastScreenSnapshot
        val nextUnchanged = if (sameAsLast) unchangedCount + 1 else 0

        val frameMsg = "MY_BOOKINGS frame (left=$scrollsLeft, screen=${analysis.screen}, reason=${analysis.confidenceReason}, " +
            "cardContainer=$foundCardContainer, frameTickets=${parsedOnPage.size}, totalCollected=${collectedTickets.size}, unchanged=$nextUnchanged)"
        Log.i(TAG, frameMsg)
        MelloLogger.i("Prev", frameMsg)

        if (scrollsLeft <= 0 || nextUnchanged >= 2) {
            val finishMsg = "Finished MY_BOOKINGS scan: collected=${collectedTickets.size} (scrollsLeft=$scrollsLeft, unchanged=$nextUnchanged)"
            Log.i(TAG, finishMsg)
            MelloLogger.i("Prev", finishMsg)
            collectedTickets.values.forEachIndexed { idx, t ->
                val tMsg = "  ticket[$idx]: date='${t.targetDate}' meal='${t.mealType}' rest='${t.restaurant}'"
                Log.i(TAG, tMsg)
                MelloLogger.i("Prev", tMsg)
            }
            onDone(collectedTickets.values.toList())
            return
        }

        showHud(
            "التمرير للأسفل لقراءة وتأكيد التذاكر (${collectedTickets.size})...",
            "Scrolling to verify all tickets (${collectedTickets.size})...",
            "Défilement pour vérifier les tickets (${collectedTickets.size})..."
        )

        fun continueAfterScroll() {
            postStep(850L) {
                scrollAndCollectAllBookings(
                    collectedTickets = collectedTickets,
                    lastScreenSnapshot = effectiveSnapshot,
                    unchangedCount = nextUnchanged,
                    scrollsLeft = scrollsLeft - 1,
                    carriedDateHeader = nextCarriedDate,
                    loadingWaitsLeft = loadingWaitsLeft,
                    unknownWaitsLeft = 3,
                    onDone = onDone
                )
            }
        }

        fun fallbackNodeScroll() {
            val performed = scrollableNodeInfo?.node?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) ?: false
            Log.w(TAG, "MY_BOOKINGS fallback ACTION_SCROLL_FORWARD performed=$performed")
            continueAfterScroll()
        }

        // Zero-fling controlled drag-and-hold swipe on ScrollView center; fall back to ACTION_SCROLL_FORWARD if cancelled
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val metrics = resources.displayMetrics
            val sb = scrollBounds
            val cx = (sb?.exactCenterX() ?: (metrics.widthPixels * 0.5f))
                .coerceIn(metrics.widthPixels * 0.35f, metrics.widthPixels * 0.65f)
            val rawStartY = if (sb != null) minOf((sb.bottom - 380).toFloat(), metrics.heightPixels * 0.75f) else metrics.heightPixels * 0.75f
            val rawEndY = if (sb != null) maxOf((sb.top + 220).toFloat(), metrics.heightPixels * 0.30f) else metrics.heightPixels * 0.30f
            val startY = rawStartY.coerceIn(metrics.heightPixels * 0.50f, metrics.heightPixels * 0.80f)
            val endY = rawEndY.coerceIn(metrics.heightPixels * 0.20f, startY - 250f)

            val dragPath = Path().apply {
                moveTo(cx, startY)
                lineTo(cx, endY)
            }
            val dragStroke = GestureDescription.StrokeDescription(dragPath, 0L, 460L, true)
            val dragGesture = GestureDescription.Builder()
                .addStroke(dragStroke)
                .build()
            val dispatched = dispatchGesture(dragGesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    val holdPath = Path().apply {
                        moveTo(cx, endY)
                        lineTo(cx, endY - 1f)
                    }
                    val holdStroke = dragStroke.continueStroke(holdPath, 0L, 140L, false)
                    val holdGesture = GestureDescription.Builder()
                        .addStroke(holdStroke)
                        .build()
                    val holdDispatched = dispatchGesture(holdGesture, object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            continueAfterScroll()
                        }
                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            continueAfterScroll()
                        }
                    }, null)
                    if (!holdDispatched) {
                        continueAfterScroll()
                    }
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    fallbackNodeScroll()
                }
            }, null)
            if (!dispatched) {
                fallbackNodeScroll()
            }
        } else {
            fallbackNodeScroll()
        }
    }

    private fun exitMyBookingsSafely(ex: Float, ey: Float, onExited: () -> Unit) {
        val screen = detectCurrentScreen()
        if (screen == ProgresScreen.NOT_IN_PROGRES) {
            if (activeSessionToken != null && !CalibrationOverlayService.isRecordingActive) {
                recoverAndResumeProgres("exit_my_bookings_closed")
            } else {
                onExited()
            }
            return
        }
        if (screen != ProgresScreen.MY_BOOKINGS) {
            dismissPopupIfPresent { onExited() }
            return
        }
        showHud("إغلاق صفحة حجوزاتي...", "Closing My Bookings...", "Fermeture Mes réservations...")
        clickAt(ex, ey) {
            postStep(1200L) {
                if (detectCurrentScreen() == ProgresScreen.MY_BOOKINGS) {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    postStep(1000L) { dismissPopupIfPresent { onExited() } }
                } else {
                    dismissPopupIfPresent { onExited() }
                }
            }
        }
    }

    private fun readAndMirrorBookings() {
        sessionPhase = SessionPhase.FINAL_VERIFICATION
        markProgress()
        val metrics = resources.displayMetrics
        val savedMb = calibration.getPoint(CalibrationStore.KEY_MY_BOOKINGS)
        val mbx = savedMb?.x ?: (540f * metrics.widthPixels / 1080f)
        val mby = savedMb?.y ?: (1750f * metrics.heightPixels / 2400f)
        val savedExit = calibration.getPoint(CalibrationStore.KEY_EXIT_RESERVATIONS)
        val ex = savedExit?.x ?: (92f * metrics.widthPixels / 1080f)
        val ey = savedExit?.y ?: (132f * metrics.heightPixels / 2400f)

        showHud(
            "الانتقال لحجوزاتي لتأكيد الحجز (الحواف الزرقاء نشطة حتى النهاية)...",
            "Verifying reservations in My Bookings...",
            "Vérification finale dans Mes réservations..."
        )
        postStep(BOOKING_STEP_DELAY) {
            openMyBookingsSafely(mbx, mby) { opened ->
                if (!opened) {
                    if (!isProgresInForeground()) {
                        recoverAndResumeProgres("verify_open_my_bookings_closed")
                        return@openMyBookingsSafely
                    }
                    // Self-heal once via ensureOnBookingPage before ever giving up
                    if (reconcileRetriesLeft > 0) {
                        reconcileRetriesLeft--
                        ensureOnBookingPage { onPage ->
                            if (onPage) readAndMirrorBookings()
                            else recoverAndResumeProgres("verify_could_not_open_my_bookings")
                        }
                    } else {
                        dismissPopupIfPresent {
                            finishSession(false, "تعذر فتح صفحة حجوزاتي للتحقق من التذاكر.")
                        }
                    }
                    return@openMyBookingsSafely
                }
                scrollAndCollectAllBookings { parsedTickets ->
                    if (parsedTickets.isNotEmpty()) {
                        scope.launch(Dispatchers.IO) {
                            database.mealDao().replaceMirroredTickets(parsedTickets)
                        }
                    }

                    fun ticketMatchesMeal(ticketMeal: String, meal: MealKind): Boolean {
                        val m = ticketMeal.lowercase()
                        return meal.texts.any { m.contains(it.lowercase()) } ||
                            m.contains(meal.arText.replace("الصباح", "").trim())
                    }

                    val missingBatches = mutableListOf<BookingBatch>()
                    val missingLabels = mutableListOf<String>()
                    for (batch in lastBookedPlan) {
                        val missingIndices = batch.dayNumbers.indices.filter { idx ->
                            val dateIso = batch.targetDatesIso[idx]
                            val dom = batch.dayNumbers[idx]
                            val month1Based = dateIso.split("-").getOrNull(1)?.toIntOrNull() ?: 0
                            parsedTickets.none { t ->
                                BookingPlanner.ticketMatchesDate(t.targetDate, dateIso, dom, month1Based) &&
                                    ticketMatchesMeal(t.mealType, batch.meal) &&
                                    (batch.restaurant.isBlank() || t.restaurant.isBlank() ||
                                        BookingPlanner.restaurantsMatch(t.restaurant, batch.restaurant))
                            }
                        }
                        if (missingIndices.isNotEmpty()) {
                            missingBatches.add(
                                BookingBatch(
                                    targetDatesIso = missingIndices.map { batch.targetDatesIso[it] },
                                    dayNumbers = missingIndices.map { batch.dayNumbers[it] },
                                    dayOfWeeks = missingIndices.map { batch.dayOfWeeks[it] },
                                    meal = batch.meal,
                                    restaurant = batch.restaurant
                                )
                            )
                            missingIndices.forEach { idx ->
                                missingLabels.add("${batch.meal.arText} (${batch.dayNumbers[idx]})")
                            }
                        }
                    }

                    if (missingBatches.isEmpty()) {
                        BookingPlanner.clearPendingTodo(applicationContext)
                        prefs.clearCarryOver()
                        prefs.resetDailyRetryAndReminder()
                        detectAndNotifyMismatches(previousMirroredTickets, parsedTickets, initialBookedPlan)
                        showHud(
                            "GG! تم التحقق من جميع التذاكر (${parsedTickets.size}) ✓",
                            "GG! All ${parsedTickets.size} tickets verified ✓",
                            "GG ! Tous les ${parsedTickets.size} tickets vérifiés ✓"
                        )
                        val (notifTitle, notifBody) = buildSuccessNotificationMessage(initialBookedPlan, previousMirroredTickets)
                        postStep(1200L) {
                            exitMyBookingsSafely(ex, ey) {
                                finishSession(true, notifBody, customTitle = notifTitle)
                            }
                        }
                    } else if (reconcileRetriesLeft > 0) {
                        reconcileRetriesLeft--
                        showHud(
                            "لم يتم تأكيد: ${missingLabels.joinToString("، ")} — إعادة المحاولة...",
                            "Missing: ${missingLabels.joinToString(", ")} — retrying...",
                            "Manquant : ${missingLabels.joinToString(", ")} — nouvelle tentative..."
                        )
                        postStep(1200L) {
                            exitMyBookingsSafely(ex, ey) {
                                lastBookedPlan = missingBatches
                                currentBatchIndex = 0
                                sessionPhase = SessionPhase.EXECUTING_BATCHES
                                runSmartBatch(missingBatches, 0)
                            }
                        }
                    } else {
                        val missingDesc = missingLabels.joinToString("، ")
                        BookingPlanner.savePendingTodo(applicationContext, "missing_tickets:$missingDesc")
                        BookingScheduler.scheduleRetryAfterGap(applicationContext)
                        showHud(
                            "فشل تأكيد: $missingDesc",
                            "Failed to confirm: ${missingLabels.joinToString(", ")}",
                            "Échec confirmation : ${missingLabels.joinToString(", ")}"
                        )
                        postStep(1200L) {
                            exitMyBookingsSafely(ex, ey) {
                                finishSession(false, "لم يتم تأكيد بعض الوجبات: $missingDesc")
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Parses reservation tickets read on-screen from PROGRES's "حجوزاتي" screen.
     * Ticket pattern: [Date/Header] -> Meal -> Restaurant -> Directorate -> Ticket Code (UN...) -> "مؤكد".
     */
    private fun collectRawNodeTextLines(): List<String> {
        val root = findTargetAppRoot() ?: return emptyList()
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        findAllTextNodes(root, nodes)
        val out = ArrayList<String>(nodes.size)
        for (n in nodes) {
            val txt = n.text?.toString()?.trim().orEmpty()
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            val chosen = if (txt.isNotBlank()) txt else desc
            if (chosen.isNotBlank()) {
                for (part in chosen.split('\n', '\r')) {
                    val t = part.trim()
                    if (t.isNotBlank() && t.any { it.isLetterOrDigit() }) out.add(t)
                }
            }
        }
        return out
    }

    private val ticketMealKeywords = listOf(
        "فطور الصباح", "فطور", "الغداء", "غداء", "الغذاء", "غذاء", "العشاء", "عشاء",
        "Petit-déjeuner", "Petit déjeuner", "Déjeuner", "Dîner",
        "Breakfast", "Lunch", "Dinner"
    )
    private val ticketArDaysNormalized = listOf("احد", "اثنين", "ثلاثاء", "اربعاء", "خميس", "جمعة", "سبت")
    private val ticketMonthsNormalized = listOf(
        "جانفي", "يناير", "فيفري", "فبراير", "مارس", "افريل", "ابريل", "ماي", "مايو",
        "جوان", "يونيو", "جويلية", "يوليو", "اوت", "اغسطس", "سبتمبر", "اكتوبر", "نوفمبر", "ديسمبر",
        "janvier", "février", "fevrier", "janv", "févr", "fevr", "mars", "avril", "mai", "juin",
        "juillet", "juil", "août", "aout", "septembre", "sept", "octobre", "novembre", "décembre", "decembre", "déc",
        "january", "february", "march", "april", "may", "june", "july", "august",
        "september", "october", "november", "december"
    )
    private val ticketAbbrevMonthRegex = Regex("""\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec|avr)\b""")
    private val ticketFrEnDays = listOf(
        "dimanche", "lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi",
        "sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday"
    )
    private val ticketConfirmedWords = listOf("مؤكد", "Confirmé", "Confirmed")

    private fun normalizeTicketAr(s: String): String = BookingPlanner.normalizeDigits(s)
        .replace('أ', 'ا')
        .replace('إ', 'ا')
        .replace('آ', 'ا')
        .lowercase(Locale.ROOT)

    private fun isTicketDateHeader(s: String): Boolean {
        val norm = normalizeTicketAr(s)
        if (!norm.any { it.isDigit() }) return false
        return ticketArDaysNormalized.any { norm.contains(it) } ||
            ticketMonthsNormalized.any { norm.contains(it) } ||
            ticketAbbrevMonthRegex.containsMatchIn(norm) ||
            ticketFrEnDays.any { norm.contains(it) } ||
            Regex("""\b\d{4}-\d{2}-\d{2}\b""").containsMatchIn(norm)
    }

    private fun ticketSlotKey(targetDate: String, mealType: String): String {
        val normDate = BookingPlanner.normalizeDigits(targetDate)
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace(Regex("\\s+"), " ")
            .trim()
        return "SLOT:$normDate|${mealKindOfTicket(mealType).code}"
    }

    private fun collectCardLeafTexts(node: AccessibilityNodeInfo, out: MutableList<String>, depth: Int = 0) {
        if (depth > 25) return
        val resId = node.viewIdResourceName.orEmpty()
        if (resId.endsWith("iconIcon")) return
        val cls = node.className?.toString().orEmpty()
        val txt = node.text?.toString()?.trim().orEmpty()
        if (cls.contains("TextView", ignoreCase = true) && txt.isNotBlank() && txt != "•") {
            for (part in txt.split('\n', '\r')) {
                val p = part.trim()
                if (p.isNotBlank() && p != "•" && p.any { ch -> ch !in '\uE000'..'\uF8FF' && ch.isLetterOrDigit() }) {
                    out.add(p)
                }
            }
        }
        val count = node.childCount
        for (i in 0 until count) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            collectCardLeafTexts(child, out, depth + 1)
        }
    }

    private fun parseTicketsFromScrollViewCards(analysis: ScreenAnalysis): Pair<List<BookingLog>, Boolean> {
        val scrollContainer = analysis.nodes
            .filter { it.isScrollable && it.bounds.height() > 200 && it.className.contains("ScrollView", ignoreCase = true) }
            .maxByOrNull { it.area }
            ?: analysis.nodes
                .filter { it.isScrollable && it.bounds.height() > 200 }
                .maxByOrNull { it.area }
        val scrollNode = scrollContainer?.node ?: return emptyList<BookingLog>() to false
        val container = if (scrollNode.childCount == 1) {
            try { scrollNode.getChild(0) } catch (_: Exception) { null } ?: scrollNode
        } else {
            scrollNode
        }
        val childCount = container.childCount
        if (childCount <= 0) return emptyList<BookingLog>() to false

        val tickets = mutableListOf<BookingLog>()
        val seenKeys = mutableSetOf<String>()
        for (i in 0 until childCount) {
            val cardNode = try { container.getChild(i) } catch (_: Exception) { null } ?: continue
            val leaves = ArrayList<String>(12)
            collectCardLeafTexts(cardNode, leaves)
            if (leaves.isEmpty()) continue

            val dateIdx = leaves.indexOfFirst { isTicketDateHeader(it) }
            val mealIdx = leaves.indexOfFirst { l ->
                ticketMealKeywords.any { kw -> l.trim().equals(kw, ignoreCase = true) }
            }
            // Skip partial cards whose date header or meal badge is clipped off-screen;
            // overlapping scrolls capture every card in full on the adjacent frame.
            if (dateIdx < 0 || mealIdx < 0) continue

            val rawDateLine = leaves[dateIdx].trim()
            val dateLine = rawDateLine.substringBefore("•").trim()
            val mealLine = leaves[mealIdx].trim()
            val code = leaves.firstOrNull {
                val t = it.trim()
                t.startsWith("UN") && t.length >= 10
            }?.trim() ?: ""
            val directorate = leaves.firstOrNull {
                it.startsWith("مديرية") || it.contains("الخدمات الجامعية") ||
                    it.startsWith("ديوان") ||
                    it.contains("Direction des", ignoreCase = true) ||
                    it.contains("Directorate", ignoreCase = true)
            }?.trim() ?: ""

            fun isRestaurantCandidate(cand: String): Boolean {
                val t = cand.trim()
                return t != rawDateLine &&
                    t != dateLine &&
                    t != mealLine &&
                    t != code &&
                    t != directorate &&
                    !isTicketDateHeader(t) &&
                    ticketConfirmedWords.none { t.equals(it, ignoreCase = true) } &&
                    t.length > 2
            }

            val afterMeal = if (mealIdx + 1 < leaves.size) leaves.subList(mealIdx + 1, leaves.size) else emptyList()
            val restaurant = afterMeal.firstOrNull { isRestaurantCandidate(it) }?.trim()
                ?: leaves.firstOrNull { isRestaurantCandidate(it) }?.trim()
                ?: ""

            val slotKey = ticketSlotKey(dateLine, mealLine)
            if (seenKeys.add(slotKey)) {
                tickets.add(
                    BookingLog(
                        targetDate = dateLine,
                        mealType = mealLine,
                        restaurant = restaurant.ifBlank { prefs.defaultRestaurant },
                        status = "SUCCESS",
                        details = "TICKET:$code|$directorate"
                    )
                )
            }
        }
        return tickets to true
    }

    private fun parseProgresTickets(
        lines: List<String>,
        initialDateHeader: String = ""
    ): Pair<List<BookingLog>, String> {
        val tickets = mutableListOf<BookingLog>()
        var currentDate = initialDateHeader
        val seenKeys = mutableSetOf<String>()

        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()

            // Date header like "الخميس 19 نوفمبر" or "Jeudi 19 novembre" or "2026-11-29"
            if (isTicketDateHeader(line)) {
                currentDate = line.substringBefore("•").trim()
                i++
                continue
            }

            val matchedMeal = ticketMealKeywords.firstOrNull { kw -> line.equals(kw, ignoreCase = true) }
            if (matchedMeal != null) {
                val mealName = line
                val windowSlice = lines.subList(i + 1, minOf(i + 8, lines.size))
                // Stop window at next meal or next date header so adjacent tickets never bleed into each other!
                val boundedSlice = windowSlice.takeWhile { cand ->
                    val cTrim = cand.trim()
                    !isTicketDateHeader(cTrim) && ticketMealKeywords.none { kw -> cTrim.equals(kw, ignoreCase = true) }
                }
                val code = boundedSlice.firstOrNull { it.startsWith("UN") && it.length >= 10 } ?: ""
                val directorate = boundedSlice.firstOrNull {
                    it.startsWith("مديرية") || it.contains("الخدمات الجامعية") ||
                        it.contains("Direction des œuvres", ignoreCase = true)
                } ?: ""
                val restaurant = boundedSlice.firstOrNull { candidate ->
                    candidate != code &&
                        candidate != directorate &&
                        ticketConfirmedWords.none { candidate.equals(it, ignoreCase = true) } &&
                        candidate.length > 2
                } ?: ""

                val dateLabel = currentDate.ifBlank { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
                val dedupKey = ticketSlotKey(dateLabel, mealName)
                if (seenKeys.add(dedupKey)) {
                    tickets.add(
                        BookingLog(
                            targetDate = dateLabel,
                            mealType = mealName,
                            restaurant = restaurant.ifBlank { prefs.defaultRestaurant },
                            status = "SUCCESS",
                            details = "TICKET:$code|$directorate"
                        )
                    )
                }
            }
            i++
        }
        return tickets to currentDate
    }

    private fun mealKindOfTicket(mealType: String): MealKind {
        val m = mealType.lowercase()
        return when {
            m.contains("فطور") || m.contains("breakfast") || m.contains("petit") -> MealKind.BREAKFAST
            m.contains("عشاء") || m.contains("dinner") || m.contains("dîner") -> MealKind.DINNER
            else -> MealKind.LUNCH
        }
    }

    private fun localizedMealName(meal: MealKind, lang: String): String = when (lang) {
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

    private fun buildAlreadyBookedMessage(): Pair<String, String> = when (prefs.appLanguage) {
        "fr" -> "Repas déjà réservés ✓" to "Tous vos repas pour les prochains jours sont déjà confirmés."
        "en" -> "Meals already booked ✓" to "All your meals for the upcoming days are already confirmed."
        else -> "جميع الوجبات محجوزة ✓" to "جميع وجباتك للأيام القادمة مؤكدة بالفعل."
    }

    private fun buildSuccessNotificationMessage(
        plan: List<BookingBatch>,
        previousTickets: List<BookingLog>
    ): Pair<String, String> {
        val lang = prefs.appLanguage
        if (plan.size == 1 && plan[0].targetDatesIso.size == 1) {
            val batch = plan[0]
            val dateIso = batch.targetDatesIso[0]
            val dom = batch.dayNumbers[0]
            val month1Based = dateIso.split("-").getOrNull(1)?.toIntOrNull() ?: 0
            val oldTicket = previousTickets.firstOrNull { t ->
                BookingPlanner.ticketMatchesDate(t.targetDate, dateIso, dom, month1Based) &&
                    mealKindOfTicket(t.mealType) == batch.meal
            }
            val mealName = localizedMealName(batch.meal, lang)
            if (oldTicket != null && oldTicket.restaurant.isNotBlank() && batch.restaurant.isNotBlank() &&
                !oldTicket.restaurant.equals(batch.restaurant, ignoreCase = true)
            ) {
                val title = when (lang) {
                    "fr" -> "Restaurant du $mealName modifié ✓"
                    "en" -> "$mealName restaurant changed ✓"
                    else -> "تم تغيير مطعم $mealName ✓"
                }
                val body = when (lang) {
                    "fr" -> "Votre $mealName a été changé de ${oldTicket.restaurant} à ${batch.restaurant} avec succès."
                    "en" -> "Your $mealName was changed from ${oldTicket.restaurant} to ${batch.restaurant} successfully."
                    else -> "تم تغيير $mealName من ${oldTicket.restaurant} إلى ${batch.restaurant} بنجاح."
                }
                return title to body
            }
        }

        val mealNames = plan.map { localizedMealName(it.meal, lang) }.distinct()
        val mealsStr = mealNames.joinToString(", ")
        val title = when (lang) {
            "fr" -> "Repas du jour réservés ✓"
            "en" -> "Today's meals booked ✓"
            else -> "تم حجز وجبات اليوم ✓"
        }
        val body = when (lang) {
            "fr" -> if (mealsStr.isNotBlank()) "Confirmé : $mealsStr." else "Vos réservations ont été confirmées."
            "en" -> if (mealsStr.isNotBlank()) "Confirmed: $mealsStr." else "Your meal reservations are confirmed."
            else -> if (mealsStr.isNotBlank()) "تم التأكيد: $mealsStr." else "تم تأكيد حجوزاتك بنجاح."
        }
        return title to body
    }

    /**
     * Checks if any previously mirrored ticket changed restaurant externally on PROGRES,
     * excluding (day, meal) pairs intentionally changed by [plannedBatches], and fires
     * a separate mismatch notification with Restore Old / Keep New actions.
     */
    private fun detectAndNotifyMismatches(
        previousTickets: List<BookingLog>,
        currentTickets: List<BookingLog>,
        plannedBatches: List<BookingBatch>
    ) {
        if (previousTickets.isEmpty() || currentTickets.isEmpty()) return
        val lang = prefs.appLanguage
        var mismatchIdx = 0

        for (oldT in previousTickets) {
            val oldMeal = mealKindOfTicket(oldT.mealType)
            val newT = currentTickets.firstOrNull { cur ->
                cur.targetDate == oldT.targetDate && mealKindOfTicket(cur.mealType) == oldMeal
            } ?: continue

            if (oldT.restaurant.isBlank() || newT.restaurant.isBlank()) continue
            if (oldT.restaurant.equals(newT.restaurant, ignoreCase = true)) continue

            // Skip if this session itself intentionally changed this (day, meal)
            val intentionallyChanged = plannedBatches.any { batch ->
                batch.meal == oldMeal && batch.dayNumbers.indices.any { idx ->
                    val dateIso = batch.targetDatesIso[idx]
                    val dom = batch.dayNumbers[idx]
                    val month1Based = dateIso.split("-").getOrNull(1)?.toIntOrNull() ?: 0
                    BookingPlanner.ticketMatchesDate(newT.targetDate, dateIso, dom, month1Based)
                }
            }
            if (intentionallyChanged) continue

            // Find matching future bookable day (today+1..today+3) if applicable so Restore Old can rebook
            var matchedIso: String? = null
            var matchedDom: Int? = null
            var matchedDow: Int? = null
            val isoFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            for (offset in 1..3) {
                val c = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, offset) }
                val iso = isoFmt.format(c.time)
                val dom = c.get(java.util.Calendar.DAY_OF_MONTH)
                val m1 = c.get(java.util.Calendar.MONTH) + 1
                if (BookingPlanner.ticketMatchesDate(newT.targetDate, iso, dom, m1)) {
                    matchedIso = iso
                    matchedDom = dom
                    matchedDow = c.get(java.util.Calendar.DAY_OF_WEEK)
                    break
                }
            }

            val notifKey = "${newT.targetDate}|${oldMeal.code}"
            val idx = mismatchIdx++
            queuedMismatches[notifKey] = {
                NotificationHelper.showRestaurantMismatch(
                    context = applicationContext,
                    lang = lang,
                    targetDate = newT.targetDate,
                    ticketMealType = newT.mealType,
                    dateIso = matchedIso,
                    dayOfMonth = matchedDom,
                    dayOfWeek = matchedDow,
                    meal = oldMeal,
                    oldRestaurant = oldT.restaurant,
                    newRestaurant = newT.restaurant,
                    notifId = Constants.NOTIFICATION_ID_MISMATCH_BASE + idx
                )
            }
        }
    }

    private fun finishSession(success: Boolean, details: String, customTitle: String? = null) {
        val wasManual = isManualTriggerMode
        stepGeneration++
        handler.removeCallbacks(sessionWatchRunnable)
        clearTwoFaCodeWait()
        activeSessionToken = null
        isExecutingBookingLoop = false
        isAutoLoginOnlyMode = false
        isDryRunTestMode = false
        isManualTriggerMode = false
        sessionPhase = SessionPhase.NAVIGATING_TO_BOOKING
        currentBatchIndex = 0
        hideHud()
        restoreDnd()
        if (success) {
            com.mealbooker.app.actions.MelloBrain.onBookingSessionSuccess(applicationContext)
            if (wasManual) {
                try {
                    val backToMello = Intent(applicationContext, com.mealbooker.app.MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    }
                    startActivity(backToMello)
                } catch (_: Exception) {}
            }
        }

        val isChangeRun = success && (
            customTitle?.contains("تغيير") == true ||
                customTitle?.contains("changed", ignoreCase = true) == true ||
                customTitle?.contains("modifié", ignoreCase = true) == true
            )
        val dayConfig = BookingScheduler.getTodayEffectiveConfig(prefs)
        val shouldNotify = if (!success) (prefs.notifyOnFailure || dayConfig.alarmEnabled)
        else if (isChangeRun) prefs.notifyOnChanged
        else prefs.notifyOnSuccess

        if (success) {
            com.mealbooker.app.actions.UserHabitLearner.recordAnswered(applicationContext)
            BookingScheduler.sleepUntilPreMidnightCheck(applicationContext)
        } else if (dayConfig.reminderEnabled) {
            BookingScheduler.scheduleRecheckIn30Min(applicationContext)
            BookingScheduler.scheduleNextReminder(applicationContext)
        }

        if (shouldNotify) {
            val defaultTitle = when (prefs.appLanguage) {
                "fr" -> if (success) "Réservation confirmée ✓" else "Alerte réservation ⚠️"
                "en" -> if (success) "Reservation confirmed ✓" else "Booking alert ⚠️"
                else -> if (success) "تم تأكيد الحجز ✓" else "تنبيه الحجز ⚠️"
            }
            NotificationHelper.showBookingResult(
                context = applicationContext,
                success = success,
                title = customTitle ?: defaultTitle,
                body = details,
                isChange = isChangeRun
            )
        }

        // Flush queued mismatch notifications now that PROGRES is done & DND is restored
        if (queuedMismatches.isNotEmpty()) {
            queuedMismatches.values.forEach { it.invoke() }
            queuedMismatches.clear()
        }

        // Only return to MealBooker if user clicked Book Now; if scheduled auto run, go to Homescreen
        if (wasManual) {
            val returnIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
            }
            try {
                startActivity(returnIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to return to MainActivity", e)
            }
        } else {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    private fun clickCalibratedPoint(key: String): Boolean {
        val pt = calibration.getPoint(key) ?: return false
        val path = Path().apply { moveTo(pt.x, pt.y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun hasText(root: AccessibilityNodeInfo, text: String): Boolean {
        val list = root.findAccessibilityNodeInfosByText(text)
        return !list.isNullOrEmpty()
    }

    private fun findNodeByText(root: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? {
        val list = root.findAccessibilityNodeInfosByText(text)
        return list?.firstOrNull()
    }

    private fun findNodesByClassName(root: AccessibilityNodeInfo, className: String, result: MutableList<AccessibilityNodeInfo>) {
        if (root.className?.toString() == className) result.add(root)
        for (i in 0 until root.childCount) {
            val child = root.getChild(i) ?: continue
            findNodesByClassName(child, className, result)
        }
    }

    private fun findAllTextNodes(root: AccessibilityNodeInfo, result: MutableList<AccessibilityNodeInfo>) {
        if (!root.text.isNullOrBlank()) result.add(root)
        for (i in 0 until root.childCount) {
            val child = root.getChild(i) ?: continue
            findAllTextNodes(child, result)
        }
    }

    private fun setTextOnNode(node: AccessibilityNodeInfo, text: String) {
        val arguments = Bundle()
        arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            current = current.parent
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun createNotificationChannel() {
        NotificationHelper.ensureChannels(applicationContext)
    }

    fun showNotification(title: String, message: String) {
        NotificationHelper.showBookingResult(applicationContext, success = true, title = title, body = message)
    }

    override fun onInterrupt() {
        handler.removeCallbacks(sessionWatchRunnable)
        clearTwoFaCodeWait()
        activeSessionToken = null
        isDryRunTestMode = false
        isExecutingBookingLoop = false
        queuedMismatches.clear()
        restoreDnd()
        hideHud()
    }
}
