package com.mealbooker.app.service

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import com.mealbooker.app.Constants
import com.mealbooker.app.R
import com.mealbooker.app.data.pref.SecurePreferences

class CalibrationOverlayService : Service() {

    companion object {
        @Volatile
        var isRecordingActive: Boolean = false
            private set
    }

    private lateinit var windowManager: WindowManager
    private lateinit var panelView: View
    private lateinit var markerView: View
    private lateinit var panelParams: WindowManager.LayoutParams
    private lateinit var markerParams: WindowManager.LayoutParams
    private lateinit var calibrationStore: CalibrationStore
    private lateinit var prefs: SecurePreferences
    private val handler = Handler(Looper.getMainLooper())

    private var currentStepIndex = 0
    private var busy = false
    private var lastMismatchScreen: ProgresScreen? = null
    private var mismatchTicks = 0
    private var didRecordAppLock = false
    private var isDeferredAppLockPrompt = false
    private var isDeferredAppLockCapture = false
    private var lastPositionedScreen: ProgresScreen? = null

    private val screenWatchRunnable = object : Runnable {
        override fun run() {
            checkCurrentProgresPage()
            handler.postDelayed(this, 550L)
        }
    }

    /** Translated text holder (strict single language, never mixed). */
    class T(val ar: String, val en: String, val fr: String) {
        fun get(lang: String): String = when (lang) {
            "fr" -> fr
            "en" -> en
            else -> ar
        }
    }

    enum class Action {
        FILL_USER,        // type saved student id
        FILL_PASS,        // type saved password
        LOGIN,            // click login
        CLICK_TEXT,       // click element by text (fallback: point)
        CLICK_POINT,      // click the recorded point
        RECORD_ONLY,      // only record the position, do not click
        OPEN_LIST,        // click dropdown and start reading the list
        HARVEST_LIST      // read the whole list after the user scrolled to the bottom
    }

    data class StepDef(
        val key: String,
        val badge: T,
        val desc: T,
        val defaultX: Float,
        val defaultY: Float,
        val action: Action,
        val expectedScreen: ProgresScreen,
        val texts: List<String> = emptyList(),
        val afterClickDelay: Long = 1200L,
        val noSkip: Boolean = false,
        val noMarker: Boolean = false,
        val noPrev: Boolean = false
    )

    // Default positions measured from the real PROGRES screens (1080x2400 reference)
    private val steps = listOf(
        StepDef(
            CalibrationStore.KEY_LOCK_USE_PASSWORD,
            T("[ 🔓 ] الدخول بكلمة المرور", "[ 🔓 ] Use Password", "[ 🔓 ] Utiliser mot de passe"),
            T("ضع المؤشر فوق زر: تسجيل الدخول بكلمة المرور ثم اضغط التالي ليتم تسجيله والضغط عليه",
                "Place the marker over 'Log in with password', then tap Next to record & press it",
                "Placez le marqueur sur 'Se connecter avec mot de passe' puis appuyez sur Suivant"),
            480f, 1835f, Action.CLICK_TEXT, ProgresScreen.APP_LOCKED, Constants.LOGIN_WITH_PASSWORD_TEXTS, 1400L
        ),
        StepDef(
            CalibrationStore.KEY_USERNAME_FIELD,
            T("[ I ] رقم التسجيل", "[ I ] Registration No", "[ I ] N° Inscription"),
            T("ضع المؤشر فوق حقل: رقم التسجيل ثم اضغط التالي ليتم ملؤه تلقائياً",
                "Place the marker over the Registration Number field, then tap Next to auto-fill it",
                "Placez le marqueur sur le champ N° d'inscription puis appuyez sur Suivant pour le remplir"),
            540f, 1310f, Action.FILL_USER, ProgresScreen.LOGIN, afterClickDelay = 500L
        ),
        StepDef(
            CalibrationStore.KEY_PASSWORD_FIELD,
            T("[ 🔑 ] كلمة المرور", "[ 🔑 ] Password", "[ 🔑 ] Mot de passe"),
            T("ضع المؤشر فوق حقل: كلمة المرور ثم اضغط التالي ليتم ملؤه تلقائياً",
                "Place the marker over the Password field, then tap Next to auto-fill it",
                "Placez le marqueur sur le champ Mot de passe puis appuyez sur Suivant pour le remplir"),
            540f, 1615f, Action.FILL_PASS, ProgresScreen.LOGIN, afterClickDelay = 500L
        ),
        StepDef(
            CalibrationStore.KEY_LOGIN_BUTTON,
            T("[ 🔘 ] تسجيل الدخول", "[ 🔘 ] Login Button", "[ 🔘 ] Bouton Connexion"),
            T("ضع المؤشر فوق زر: تسجيل الدخول ثم اضغط التالي ليتم الضغط عليه",
                "Place the marker over the LOGIN button, then tap Next to press it",
                "Placez le marqueur sur le bouton Connexion puis appuyez sur Suivant pour le presser"),
            540f, 1840f, Action.LOGIN, ProgresScreen.LOGIN, afterClickDelay = 1600L
        ),
        StepDef(
            CalibrationStore.KEY_2FA_SKIP,
            T("[ ⏭ ] لاحقاً (تخطي)", "[ ⏭ ] Later (Skip 2FA)", "[ ⏭ ] Plus tard"),
            T("ضع المؤشر فوق زر: لاحقاً (أو اضغط تخطي إن لم تظهر صفحة المصادقة)",
                "Place the marker over the 'Later' button (or tap Skip if the 2FA page did not appear)",
                "Placez le marqueur sur 'Plus tard' (ou appuyez sur Ignorer si la page 2FA n'apparaît pas)"),
            500f, 2140f, Action.CLICK_TEXT, ProgresScreen.TWO_FA, Constants.TWO_FA_LATER_TEXTS, 1500L
        ),
        StepDef(
            CalibrationStore.KEY_SERVICES_CARD,
            T("[ 🏛 ] خدمات جامعية", "[ 🏛 ] University Services", "[ 🏛 ] Services univ."),
            T("ضع المؤشر فوق بطاقة: خدمات جامعية", "Place the marker over the University Services card",
                "Placez le marqueur sur la carte Services universitaires"),
            275f, 1860f, Action.CLICK_TEXT, ProgresScreen.PORTAL_HOME, Constants.SERVICES_CARD_TEXTS, 1400L
        ),
        StepDef(
            CalibrationStore.KEY_MEALS_CARD,
            T("[ 🍽 ] الإطعام", "[ 🍽 ] Meals Service", "[ 🍽 ] Restauration"),
            T("ضع المؤشر فوق بطاقة: الإطعام", "Place the marker over the Meals card",
                "Placez le marqueur sur la carte Restauration"),
            270f, 670f, Action.CLICK_TEXT, ProgresScreen.SERVICES_MENU, Constants.MEALS_CARD_TEXTS, 1500L
        ),
        StepDef(
            CalibrationStore.KEY_DAY_CARD_1,
            T("[ 1 ] اليوم الأول", "[ 1 ] First Day", "[ 1 ] Premier jour"),
            T("ضع المؤشر فوق اليوم الأول (يكون محدداً تلقائياً لذلك لن يتم الضغط عليه)",
                "Place the marker over the first day (it is selected by default, so it will not be tapped)",
                "Placez le marqueur sur le premier jour (sélectionné par défaut, il ne sera pas pressé)"),
            210f, 554f, Action.RECORD_ONLY, ProgresScreen.BOOKING_PAGE
        ),
        StepDef(
            CalibrationStore.KEY_DAY_CARD_2,
            T("[ 2 ] اليوم الثاني", "[ 2 ] Second Day", "[ 2 ] Deuxième jour"),
            T("ضع المؤشر فوق اليوم الثاني ثم اضغط التالي ليتم تحديده",
                "Place the marker over the second day, then tap Next to select it",
                "Placez le marqueur sur le deuxième jour puis appuyez sur Suivant pour le sélectionner"),
            540f, 554f, Action.CLICK_POINT, ProgresScreen.BOOKING_PAGE, afterClickDelay = 600L
        ),
        StepDef(
            CalibrationStore.KEY_DAY_CARD_3,
            T("[ 3 ] اليوم الثالث", "[ 3 ] Third Day", "[ 3 ] Troisième jour"),
            T("ضع المؤشر فوق اليوم الثالث ثم اضغط التالي ليتم تحديده",
                "Place the marker over the third day, then tap Next to select it",
                "Placez le marqueur sur le troisième jour puis appuyez sur Suivant pour le sélectionner"),
            870f, 554f, Action.CLICK_POINT, ProgresScreen.BOOKING_PAGE, afterClickDelay = 600L
        ),
        StepDef(
            CalibrationStore.KEY_RESTAURANT_DROPDOWN,
            T("[ 📍 ] قائمة المطعم", "[ 📍 ] Restaurant Dropdown", "[ 📍 ] Menu restaurant"),
            T("ضع المؤشر فوق قائمة: المطعم ثم اضغط التالي لفتحها وتحميل المطاعم (لا يمكن المتابعة حتى تتحمل القائمة)",
                "Place the marker over the Restaurant dropdown, then tap Next to open & load restaurants (must load to continue)",
                "Placez le marqueur sur le menu Restaurant puis appuyez sur Suivant pour charger la liste"),
            540f, 860f, Action.OPEN_LIST, ProgresScreen.BOOKING_PAGE, afterClickDelay = 1000L, noSkip = true
        ),
        StepDef(
            CalibrationStore.KEY_MEAL_BREAKFAST,
            T("[ ☕ ] فطور الصباح", "[ ☕ ] Breakfast", "[ ☕ ] Petit-déjeuner"),
            T("ضع المؤشر فوق زر: فطور الصباح ثم اضغط التالي ليتم تحديده",
                "Place the marker over the Breakfast button, then tap Next to select it",
                "Placez le marqueur sur Petit-déjeuner puis appuyez sur Suivant pour le sélectionner"),
            890f, 1218f, Action.CLICK_POINT, ProgresScreen.BOOKING_PAGE, afterClickDelay = 600L
        ),
        StepDef(
            CalibrationStore.KEY_MEAL_LUNCH,
            T("[ 🍔 ] الغداء", "[ 🍔 ] Lunch", "[ 🍔 ] Déjeuner"),
            T("ضع المؤشر فوق زر: الغداء ثم اضغط التالي ليتم تحديده",
                "Place the marker over the Lunch button, then tap Next to select it",
                "Placez le marqueur sur Déjeuner puis appuyez sur Suivant pour le sélectionner"),
            540f, 1218f, Action.CLICK_POINT, ProgresScreen.BOOKING_PAGE, afterClickDelay = 600L
        ),
        StepDef(
            CalibrationStore.KEY_MEAL_DINNER,
            T("[ 🌙 ] العشاء", "[ 🌙 ] Dinner", "[ 🌙 ] Dîner"),
            T("ضع المؤشر فوق زر: العشاء ثم اضغط التالي ليتم تحديده",
                "Place the marker over the Dinner button, then tap Next to select it",
                "Placez le marqueur sur Dîner puis appuyez sur Suivant pour le sélectionner"),
            186f, 1218f, Action.CLICK_POINT, ProgresScreen.BOOKING_PAGE, afterClickDelay = 600L
        ),
        StepDef(
            CalibrationStore.KEY_CONFIRM_BUTTON,
            T("[ ✔ ] تأكيد الحجز", "[ ✔ ] Confirm Button", "[ ✔ ] Confirmer"),
            T("ضع المؤشر فوق زر: تأكيد (يتم تسجيل موضعه فقط ولن يتم الضغط عليه حتى لا يحدث حجز فعلي)",
                "Place the marker over the Confirm button (only its position is recorded, it is NOT pressed so no real booking happens)",
                "Placez le marqueur sur Confirmer (seule sa position est enregistrée, il n'est PAS pressé : aucune réservation réelle)"),
            540f, 1524f, Action.RECORD_ONLY, ProgresScreen.BOOKING_PAGE
        ),
        StepDef(
            CalibrationStore.KEY_MY_BOOKINGS,
            T("[ 📋 ] عرض حجوزاتي", "[ 📋 ] My Bookings", "[ 📋 ] Mes réservations"),
            T("ضع المؤشر فوق زر: عرض حجوزاتي ثم اضغط التالي ليتم فتح الصفحة",
                "Place the marker over the My Bookings button, then tap Next to open the page",
                "Placez le marqueur sur Mes réservations puis appuyez sur Suivant pour ouvrir la page"),
            540f, 1750f, Action.CLICK_TEXT, ProgresScreen.BOOKING_PAGE, Constants.MY_BOOKINGS_TEXTS, 1500L
        ),
        StepDef(
            CalibrationStore.KEY_EXIT_RESERVATIONS,
            T("[ ⬅ ] خروج من الحجوزات", "[ ⬅ ] Exit Reservations", "[ ⬅ ] Quitter les réservations"),
            T("ضع المؤشر فوق زر الخروج (✕) من صفحة حجوزاتي ثم اضغط التالي للعودة",
                "Place the marker over the exit (✕) button on My Bookings, then tap Next to go back",
                "Placez le marqueur sur le bouton quitter (✕) de Mes réservations puis appuyez sur Suivant"),
            92f, 132f, Action.CLICK_POINT, ProgresScreen.MY_BOOKINGS, afterClickDelay = 1200L
        )
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRecordingActive = true
        lastMismatchScreen = null
        mismatchTicks = 0
        didRecordAppLock = false
        isDeferredAppLockPrompt = false
        isDeferredAppLockCapture = false
        lastPositionedScreen = null
        try { java.io.File(filesDir, "calib_pos_log.txt").writeText("") } catch (_: Exception) {}
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        calibrationStore = CalibrationStore(applicationContext)
        prefs = SecurePreferences(applicationContext)

        launchProgresApp()
        initViews()
        updateStepUI()
        handler.postDelayed(screenWatchRunnable, 700L)
    }

    private fun launchProgresApp() {
        val launchIntent = packageManager.getLaunchIntentForPackage("app.progres.webetu")
            ?: Intent(Intent.ACTION_MAIN).apply {
                component = ComponentName("app.progres.webetu", "app.progres.webetu.MainActivity")
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            startActivity(launchIntent)
            ProgresAccessibilityService.instance?.startRecordingBiometricWatch()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun initViews() {
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val displayMetrics = resources.displayMetrics
        val screenWidth = displayMetrics.widthPixels
        val screenHeight = displayMetrics.heightPixels

        panelParams = WindowManager.LayoutParams(
            screenWidth - 28,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 14
            y = (screenHeight * 0.72f).toInt()
        }

        markerParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenWidth * 0.5f).toInt() - 75
            y = 1200
        }

        val inflater = LayoutInflater.from(this)
        panelView = inflater.inflate(R.layout.overlay_panel, null)
        markerView = inflater.inflate(R.layout.overlay_marker, null)

        applyAdaptiveScaling(screenWidth, screenHeight)
        setupPanelDrag(screenWidth, screenHeight)
        setupMarkerDrag(screenWidth, screenHeight)
        setupPanelButtons()

        windowManager.addView(panelView, panelParams)
        windowManager.addView(markerView, markerParams)
    }

    /**
     * Scales the Style #18 floating ring, tooltip card width/padding, button heights,
     * and text sizes proportionally to the phone's dp width (360dp baseline) so it looks
     * crisp and consistent across compact 720p, standard 1080p, and large QHD+ screens.
     */
    private fun applyAdaptiveScaling(screenWidth: Int, screenHeight: Int) {
        val dm = resources.displayMetrics
        val density = dm.density
        val widthDp = screenWidth / density
        val scale = (widthDp / 360f).coerceIn(0.84f, 1.18f)

        // Adaptive panel width (~94% of screen width, capped cleanly for tablets/wide phones)
        val maxPanelWidthPx = (440f * density).toInt()
        val targetPanelWidth = (screenWidth * 0.94f).toInt().coerceAtMost(maxPanelWidthPx)
        panelParams.width = targetPanelWidth
        panelParams.x = ((screenWidth - targetPanelWidth) / 2).coerceAtLeast(8)

        // Scale circular progress ring
        val ringView = panelView.findViewById<CalibrationRingView>(R.id.calibrationRingView)
        val ringSizePx = (56f * scale * density).toInt()
        (ringView.layoutParams as? android.widget.LinearLayout.LayoutParams)?.let { lp ->
            lp.width = ringSizePx
            lp.height = ringSizePx
            lp.marginEnd = (10f * scale * density).toInt()
            ringView.layoutParams = lp
        }

        // Scale tooltip padding & typography
        val tooltipCard = panelView.findViewById<View>(R.id.tooltipCard)
        val padH = (12f * scale * density).toInt()
        val padV = (10f * scale * density).toInt()
        tooltipCard.setPadding(padH, padV, padH, padV)

        panelView.findViewById<TextView>(R.id.tvStepTitle)
            .setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f * scale)
        panelView.findViewById<TextView>(R.id.tvInstructionDesc)
            .setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f * scale)

        val btnHeightPx = (34f * scale * density).toInt()
        listOf(R.id.btnPrevStep, R.id.btnSkipStep, R.id.btnNextStep).forEach { id ->
            val btn = panelView.findViewById<Button>(id)
            btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f * scale)
            btn.layoutParams = btn.layoutParams.apply { height = btnHeightPx }
        }
    }

    private fun logPanelPosition(eventTag: String) {
        val dm = resources.displayMetrics
        val step = steps.getOrNull(currentStepIndex) ?: return
        val xRatio = panelParams.x.toFloat() / dm.widthPixels.toFloat()
        val yRatio = panelParams.y.toFloat() / dm.heightPixels.toFloat()
        val line = "event=$eventTag stepIdx=$currentStepIndex key=${step.key} screen=${step.expectedScreen} " +
            "xRatio=${"%.4f".format(java.util.Locale.US, xRatio)} " +
            "yRatio=${"%.4f".format(java.util.Locale.US, yRatio)} " +
            "raw=(${panelParams.x},${panelParams.y}) res=${dm.widthPixels}x${dm.heightPixels} density=${dm.density}"
        Log.i("MelloCalibPos", line)
        try {
            java.io.File(filesDir, "calib_pos_log.txt").appendText("$line\n")
        } catch (_: Exception) {}
    }

    private fun setupPanelDrag(screenWidth: Int, screenHeight: Int) {
        val panelHeader = panelView.findViewById<View>(R.id.panelHeader)
        val ringView = panelView.findViewById<View>(R.id.calibrationRingView)
        var initX = 0
        var initY = 0
        var touchStartX = 0f
        var touchStartY = 0f

        val dragListener = View.OnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = panelParams.x
                    initY = panelParams.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    panelParams.x = (initX + (event.rawX - touchStartX).toInt()).coerceIn(0, screenWidth - 100)
                    panelParams.y = (initY + (event.rawY - touchStartY).toInt()).coerceIn(40, screenHeight - 200)
                    windowManager.updateViewLayout(panelView, panelParams)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    logPanelPosition("drag_drop")
                    true
                }
                else -> false
            }
        }
        panelHeader.setOnTouchListener(dragListener)
        ringView.setOnTouchListener(dragListener)
    }

    private fun setupMarkerDrag(screenWidth: Int, screenHeight: Int) {
        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f

        markerView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = markerParams.x
                    initialY = markerParams.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val circle = markerView.findViewById<View>(R.id.markerCircle)
                    val halfW = markerView.width / 2
                    val centerOffsetY = circle.top + circle.height / 2
                    val minX = -halfW + 10
                    val maxX = screenWidth - halfW - 10
                    val minY = -centerOffsetY + 10
                    val maxY = screenHeight - centerOffsetY - 10
                    markerParams.x = (initialX + (event.rawX - touchStartX).toInt()).coerceIn(minX, maxX)
                    markerParams.y = (initialY + (event.rawY - touchStartY).toInt()).coerceIn(minY, maxY)
                    windowManager.updateViewLayout(markerView, markerParams)
                    true
                }
                else -> false
            }
        }
    }

    private fun setupPanelButtons() {
        val btnCancel = panelView.findViewById<Button>(R.id.btnCancelOverlay)
        val btnPrev = panelView.findViewById<Button>(R.id.btnPrevStep)
        val btnSkip = panelView.findViewById<Button>(R.id.btnSkipStep)
        val btnNext = panelView.findViewById<Button>(R.id.btnNextStep)

        btnCancel.setOnClickListener { stopSelf() }

        btnPrev.setOnClickListener {
            if (busy) return@setOnClickListener
            if (currentStepIndex > 0 && !steps[currentStepIndex].noPrev) {
                leaveStep()
                val detected = ProgresAccessibilityService.instance?.detectCurrentScreen()
                val pageMatchIdx = if (detected != null && detected != steps[currentStepIndex].expectedScreen) {
                    steps.indexOfLast { it.expectedScreen == detected }.takeIf { it in 0 until currentStepIndex }
                } else null
                currentStepIndex = pageMatchIdx ?: (currentStepIndex - 1)
                updateStepUI()
            }
        }

        btnSkip.setOnClickListener {
            if (busy) return@setOnClickListener
            if (isDeferredAppLockPrompt || isDeferredAppLockCapture) {
                finishCalibration()
                return@setOnClickListener
            }
            if (!steps[currentStepIndex].noSkip) {
                leaveStep()
                advanceToNextStep()
            }
        }

        btnNext.setOnClickListener {
            if (busy) return@setOnClickListener
            handleNextAction()
        }
    }

    /** Called when leaving a step without confirming it. */
    private fun leaveStep() {
        if (steps[currentStepIndex].action == Action.HARVEST_LIST) {
            ProgresAccessibilityService.instance?.stopHarvest()
        }
    }

    /** Screen position of the circle's centre (the real click point). */
    private fun markerCenter(): Pair<Float, Float> {
        val circle = markerView.findViewById<View>(R.id.markerCircle)
        val cx = markerParams.x + circle.left + circle.width / 2f
        val cy = markerParams.y + circle.top + circle.height / 2f
        return Pair(cx, cy)
    }

    /** Places the marker so that the circle's centre sits exactly on (targetX, targetY). */
    private fun placeMarkerCenter(targetX: Float, targetY: Float) {
        val density = resources.displayMetrics.density
        val screenHeight = resources.displayMetrics.heightPixels
        val container = markerView as android.widget.LinearLayout
        val label = markerView.findViewById<TextView>(R.id.tvMarkerLabel)
        val circle = markerView.findViewById<View>(R.id.markerCircle)

        // Flip label below the crosshair when targeting the top edge so it stays visible
        val labelBelow = targetY < screenHeight * 0.25f
        container.removeAllViews()
        val labelLp = label.layoutParams as android.widget.LinearLayout.LayoutParams
        if (labelBelow) {
            labelLp.topMargin = (4 * density).toInt()
            labelLp.bottomMargin = 0
            label.layoutParams = labelLp
            container.addView(circle)
            container.addView(label)
        } else {
            labelLp.topMargin = 0
            labelLp.bottomMargin = (4 * density).toInt()
            label.layoutParams = labelLp
            container.addView(label)
            container.addView(circle)
        }

        markerView.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val offsetX = markerView.measuredWidth / 2f
        val offsetY = if (labelBelow) {
            circle.measuredHeight / 2f
        } else {
            label.measuredHeight + 4f * density + circle.measuredHeight / 2f
        }
        markerParams.x = (targetX - offsetX).toInt()
        markerParams.y = (targetY - offsetY).toInt()
    }

    private fun handleNextAction() {
        val lang = prefs.appLanguage
        val service = ProgresAccessibilityService.instance

        // Deferred App Lock Phase A: user confirmed restarting PROGRES so the App Lock screen appears
        if (isDeferredAppLockPrompt) {
            isDeferredAppLockPrompt = false
            isDeferredAppLockCapture = true
            currentStepIndex = 0 // KEY_LOCK_USE_PASSWORD
            busy = true
            markerView.visibility = View.GONE
            service?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
            handler.postDelayed({
                val relaunch = packageManager.getLaunchIntentForPackage("app.progres.webetu")
                    ?: Intent(Intent.ACTION_MAIN).apply {
                        component = ComponentName("app.progres.webetu", "app.progres.webetu.MainActivity")
                        addCategory(Intent.CATEGORY_LAUNCHER)
                    }
                relaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                try {
                    startActivity(relaunch)
                    ProgresAccessibilityService.instance?.startRecordingBiometricWatch()
                } catch (_: Exception) {}
                handler.postDelayed({
                    busy = false
                    updateStepUI()
                }, 1400L)
            }, 700L)
            return
        }

        logPanelPosition("step_confirmed")
        val step = steps[currentStepIndex]

        if (service == null && step.action != Action.RECORD_ONLY && !isDeferredAppLockCapture) {
            Toast.makeText(
                this,
                T("خدمة إمكانية الوصول غير متصلة!", "Accessibility service is not connected!",
                    "Le service d'accessibilité n'est pas connecté !").get(lang),
                Toast.LENGTH_LONG
            ).show()
            return
        }

        if (step.action == Action.HARVEST_LIST) {
            val activeService = service ?: return
            finishListStep(activeService, lang)
            return
        }

        val (cx, cy) = markerCenter()
        calibrationStore.savePoint(step.key, cx, cy)
        if (step.key == CalibrationStore.KEY_LOCK_USE_PASSWORD) {
            didRecordAppLock = true
        }

        // Deferred App Lock Phase B: recorded "Log in with password" at the very end -> finish immediately!
        if (isDeferredAppLockCapture) {
            finishCalibration()
            return
        }

        // Hide marker and wait briefly so WindowManager removes its touch surface before tapping PROGRES
        busy = true
        markerView.visibility = View.GONE

        if (step.action == Action.OPEN_LIST) {
            val activeService = service ?: return
            val tvInstructionDesc = panelView.findViewById<TextView>(R.id.tvInstructionDesc)
            handler.postDelayed({
                activeService.openRestaurantListWithRetry(
                    cx, cy, maxAttempts = 1,
                    onAttempt = { _, _ ->
                        tvInstructionDesc.text = T(
                            "جاري فتح قائمة المطاعم وقراءة الأسماء...",
                            "Opening restaurant list & reading names...",
                            "Ouverture et lecture de la liste..."
                        ).get(lang)
                    },
                    onResult = { hasItems ->
                        val names = activeService.stopHarvest()
                        if (hasItems && names.isNotEmpty()) {
                            calibrationStore.cachedRestaurantsOrdered = names
                            Toast.makeText(
                                this,
                                T("تم تحميل ${names.size} مطعم بنجاح ✓", "${names.size} restaurants loaded ✓", "${names.size} restaurants chargés ✓").get(lang),
                                Toast.LENGTH_SHORT
                            ).show()
                            service.closeOpenList {
                                busy = false
                                advanceToNextStep()
                            }
                        } else {
                            busy = false
                            Toast.makeText(
                                this,
                                T(
                                    "لم تتحمل قائمة المطاعم — أعد المحاولة بالضغط على التالي",
                                    "Restaurant list failed to load — tap Next to retry",
                                    "Échec du chargement — appuyez sur Suivant pour réessayer"
                                ).get(lang),
                                Toast.LENGTH_LONG
                            ).show()
                            updateStepUI()
                        }
                    }
                )
            }, 90L)
            return
        }

        handler.postDelayed({
            when (step.action) {
                Action.FILL_USER -> {
                    if (prefs.studentId.isNotBlank()) service?.fillUsername(prefs.studentId, cx, cy)
                }
                Action.FILL_PASS -> {
                    if (prefs.password.isNotBlank()) service?.fillPassword(prefs.password, cx, cy)
                }
                Action.LOGIN -> service?.performLoginClick(cx, cy)
                Action.CLICK_TEXT -> service?.clickTargetElement(step.texts, cx, cy)
                Action.CLICK_POINT -> service?.clickAt(cx, cy)
                Action.RECORD_ONLY, Action.OPEN_LIST, Action.HARVEST_LIST -> {}
            }

            handler.postDelayed({
                busy = false
                advanceToNextStep()
            }, if (step.action == Action.RECORD_ONLY) 50L else step.afterClickDelay)
        }, if (step.action == Action.RECORD_ONLY) 0L else 90L)
    }

    private fun finishListStep(service: ProgresAccessibilityService, lang: String) {
        val names = service.stopHarvest()
        if (names.isEmpty()) {
            Toast.makeText(
                this,
                T("لم تتم قراءة أي مطعم! تأكد أن القائمة مفتوحة ومرّرها إلى الأسفل ثم أعد المحاولة",
                    "No restaurant was read! Make sure the list is open, scroll it down, then try again",
                    "Aucun restaurant lu ! Vérifiez que la liste est ouverte, faites-la défiler puis réessayez").get(lang),
                Toast.LENGTH_LONG
            ).show()
            service.startHarvest()
            return
        }
        calibrationStore.cachedRestaurantsOrdered = names
        Toast.makeText(
            this,
            T("تم حفظ ${names.size} مطعم", "${names.size} restaurants saved", "${names.size} restaurants enregistrés").get(lang),
            Toast.LENGTH_SHORT
        ).show()

        busy = true
        service.closeOpenList {
            busy = false
            advanceToNextStep()
        }
    }

    private fun advanceToNextStep() {
        currentStepIndex++
        if (currentStepIndex < steps.size) {
            updateStepUI()
        } else if (!didRecordAppLock) {
            // PROGRES didn't show the App Lock ("Use password") page earlier — offer to relaunch
            // PROGRES as the final step so the user can mark it now!
            currentStepIndex = steps.lastIndex
            isDeferredAppLockPrompt = true
            updateStepUI()
        } else {
            finishCalibration()
        }
    }

    private fun finishCalibration() {
        isDeferredAppLockPrompt = false
        isDeferredAppLockCapture = false
        calibrationStore.isCalibrated = true
        val toast = T("تم حفظ إعدادات المعايرة بنجاح !", "Calibration completed successfully!",
            "Calibrage terminé avec succès !").get(prefs.appLanguage)
        Toast.makeText(this, toast, Toast.LENGTH_LONG).show()
        returnToMealBookerApp()
        stopSelf()
    }

    private fun returnToMealBookerApp() {
        val returnIntent = Intent(this, com.mealbooker.app.MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }
        try {
            startActivity(returnIntent)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun checkCurrentProgresPage() {
        if (busy || currentStepIndex >= steps.size) return
        val service = ProgresAccessibilityService.instance ?: return

        // Hide the entire recorder overlay whenever the user leaves PROGRES (e.g. homescreen or other apps)
        if (!service.isProgresInForeground()) {
            if (panelView.visibility != View.GONE) {
                panelView.visibility = View.GONE
            }
            if (markerView.visibility != View.GONE) {
                markerView.visibility = View.GONE
            }
            return
        }

        if (panelView.visibility != View.VISIBLE) {
            panelView.visibility = View.VISIBLE
            updateStepUI()
        }

        val detected = service.detectCurrentScreen()

        if (detected == ProgresScreen.NOT_IN_PROGRES ||
            detected == ProgresScreen.LOADING ||
            detected == ProgresScreen.UNKNOWN ||
            detected == ProgresScreen.OTHER_TAB
        ) {
            return
        }

        if (detected == ProgresScreen.APP_LOCKED && service.isBiometricBlockingProgres()) {
            service.dismissBiometricPrompt()
        }

        // During deferred App Lock relaunch prompt or capture at the end, do not auto-jump away!
        if (isDeferredAppLockPrompt || isDeferredAppLockCapture) {
            return
        }

        // Continuous live page sync: NEVER show an instruction that belongs to a different PROGRES page!
        val currentStep = steps[currentStepIndex]
        if (currentStep.expectedScreen == detected) {
            lastMismatchScreen = null
            mismatchTicks = 0
            return
        }

        // Require 2 consecutive ticks (~1.1s) on a different page (or 1 tick for APP_LOCKED) so
        // fast screen transitions never flicker, then snap immediately to that page's first step.
        if (lastMismatchScreen == detected) {
            mismatchTicks++
        } else {
            lastMismatchScreen = detected
            mismatchTicks = 1
        }
        val neededTicks = if (detected == ProgresScreen.APP_LOCKED) 1 else 2
        if (mismatchTicks >= neededTicks) {
            val targetIdx = steps.indexOfFirst { it.expectedScreen == detected }
            // Forward-only sync for normal pages (so exiting MY_BOOKINGS on the final step never
            // jumps back to Step 8), EXCEPT blocking auth screens (APP_LOCKED / LOGIN) which must
            // ALWAYS take priority if PROGRES flashed a cached page before showing the lock screen!
            val isBlockingAuthScreen = detected == ProgresScreen.APP_LOCKED || detected == ProgresScreen.LOGIN
            val isAllowedJump = targetIdx > currentStepIndex || (isBlockingAuthScreen && targetIdx >= 0)
            if (isAllowedJump) {
                Log.i("MelloCalibPos", "Live page sync (forward): PROGRES is on $detected (was expecting ${currentStep.expectedScreen}) -> jumping to stepIdx=$targetIdx (${steps[targetIdx].key})")
                leaveStep()
                currentStepIndex = targetIdx
                lastMismatchScreen = null
                mismatchTicks = 0
                updateStepUI()
            }
        }
    }

    /**
     * Auto-positions the Style #18 floating bar using normalized screen ratios so it NEVER
     * covers the active PROGRES buttons on any phone resolution:
     * - APP_LOCKED / LOGIN: top (yRatio = 0.08) — keeps password fields & Login button 100% clear
     * - TWO_FA: middle (yRatio = 0.583) — sits cleanly above "لاحقاً"
     * - PORTAL_HOME: bottom-most (over the bottom nav bar, cleanly under the "خدمات جامعية" card)
     * - All other pages: bottom (yRatio = 0.875) — cleanly docked at bottom
     */
    private fun applyAdaptivePanelPosition(screen: ProgresScreen) {
        if (lastPositionedScreen == screen) return
        lastPositionedScreen = screen
        val dm = resources.displayMetrics
        val fullHeight = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.height()
        } else {
            dm.heightPixels
        }
        val targetYRatio = when (screen) {
            ProgresScreen.APP_LOCKED, ProgresScreen.LOGIN -> 0.08f
            ProgresScreen.TWO_FA -> 0.583f
            ProgresScreen.PORTAL_HOME -> 1.0f
            else -> 0.875f
        }
        val estPanelH = panelView.height.takeIf { it > 0 } ?: (132f * dm.density).toInt()
        val bottomPadDp = if (screen == ProgresScreen.PORTAL_HOME) 12f else 18f
        val maxY = (fullHeight - estPanelH - (bottomPadDp * dm.density).toInt()).coerceAtLeast(40)
        panelParams.x = ((dm.widthPixels - panelParams.width) / 2).coerceAtLeast(8)
        panelParams.y = (fullHeight * targetYRatio).toInt().coerceIn(40, maxY)
        try {
            windowManager.updateViewLayout(panelView, panelParams)
        } catch (_: Exception) {}
    }

    /**
     * Uses ProgresScreenIntelligence to locate the exact live UI element on screen for [step]
     * so the green crosshair auto-snaps dead-center onto the real button on any phone size!
     * Returns null if the element is not currently exposed in the accessibility tree.
     */
    private fun resolveLiveMarkerPoint(step: StepDef): Pair<Float, Float>? {
        val service = ProgresAccessibilityService.instance ?: return null
        val analysis = service.analyzeCurrentScreen()
        if (analysis.screen != step.expectedScreen) return null
        val dm = resources.displayMetrics

        return when (step.key) {
            CalibrationStore.KEY_USERNAME_FIELD,
            CalibrationStore.KEY_PASSWORD_FIELD -> {
                val editables = analysis.nodes
                    .filter { it.isEditable || it.className.contains("EditText", ignoreCase = true) }
                    .sortedBy { it.bounds.top }
                val idx = if (step.key == CalibrationStore.KEY_USERNAME_FIELD) 0 else 1
                editables.getOrNull(idx)?.takeIf { it.bounds.width() > 60 && it.bounds.height() > 24 }
                    ?.let { Pair(it.bounds.exactCenterX(), it.bounds.exactCenterY()) }
            }
            CalibrationStore.KEY_LOGIN_BUTTON -> {
                ProgresScreenIntelligence.findBestTargetNode(
                    analysis, Constants.LOGIN_BUTTON_TEXTS, preferBottomHalf = true, screenHeight = dm.heightPixels
                )?.takeIf { it.bounds.width() > 60 && it.bounds.height() > 24 }
                    ?.let { Pair(it.bounds.exactCenterX(), it.bounds.exactCenterY()) }
            }
            CalibrationStore.KEY_LOCK_USE_PASSWORD,
            CalibrationStore.KEY_2FA_SKIP,
            CalibrationStore.KEY_SERVICES_CARD,
            CalibrationStore.KEY_MEALS_CARD,
            CalibrationStore.KEY_MY_BOOKINGS -> {
                val targets = step.texts.ifEmpty {
                    when (step.key) {
                        CalibrationStore.KEY_LOCK_USE_PASSWORD -> Constants.LOGIN_WITH_PASSWORD_TEXTS
                        CalibrationStore.KEY_2FA_SKIP -> Constants.TWO_FA_LATER_TEXTS
                        CalibrationStore.KEY_SERVICES_CARD -> Constants.SERVICES_CARD_TEXTS
                        CalibrationStore.KEY_MEALS_CARD -> Constants.MEALS_CARD_TEXTS
                        else -> Constants.MY_BOOKINGS_TEXTS
                    }
                }
                ProgresScreenIntelligence.findBestTargetNode(
                    analysis, targets,
                    preferBottomHalf = step.key == CalibrationStore.KEY_2FA_SKIP || step.key == CalibrationStore.KEY_MY_BOOKINGS,
                    screenHeight = dm.heightPixels
                )?.takeIf { it.bounds.width() > 30 && it.bounds.height() > 24 }
                    ?.let { Pair(it.bounds.exactCenterX(), it.bounds.exactCenterY()) }
            }
            CalibrationStore.KEY_DAY_CARD_1,
            CalibrationStore.KEY_DAY_CARD_2,
            CalibrationStore.KEY_DAY_CARD_3 -> {
                val offset = when (step.key) {
                    CalibrationStore.KEY_DAY_CARD_1 -> 1
                    CalibrationStore.KEY_DAY_CARD_2 -> 2
                    else -> 3
                }
                val dom = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, offset) }
                    .get(java.util.Calendar.DAY_OF_MONTH)
                val domStr = dom.toString()
                val padded = domStr.padStart(2, '0')
                analysis.nodes
                    .filter { sn ->
                        val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                        (lbl == domStr || lbl == padded || lbl.lines().any { it.trim() == domStr || it.trim() == padded }) &&
                            sn.bounds.top in 80..(dm.heightPixels * 0.72f).toInt() &&
                            sn.bounds.width() in 20..460 && sn.bounds.height() in 20..360
                    }
                    .minByOrNull { it.area }
                    ?.let { Pair(it.bounds.exactCenterX(), it.bounds.exactCenterY()) }
            }
            CalibrationStore.KEY_RESTAURANT_DROPDOWN -> {
                val hints = listOf("اختر مطعم", "اختر المطعم", "Choose a restaurant", "Choose restaurant", "Choisir un restaurant")
                analysis.nodes
                    .filter { sn ->
                        val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                        sn.bounds.top in 120..(dm.heightPixels * 0.80f).toInt() &&
                            sn.bounds.width() > 120 && sn.bounds.height() in 32..280 &&
                            hints.any { lbl.contains(it, ignoreCase = true) }
                    }
                    .minByOrNull { it.area }
                    ?.let { Pair(it.bounds.exactCenterX(), it.bounds.exactCenterY()) }
            }
            CalibrationStore.KEY_MEAL_BREAKFAST -> ProgresScreenIntelligence.findBestTargetNode(
                analysis, com.mealbooker.app.actions.MealKind.BREAKFAST.texts, screenHeight = dm.heightPixels
            )?.let { Pair(it.bounds.exactCenterX(), it.bounds.exactCenterY()) }
            CalibrationStore.KEY_MEAL_LUNCH -> ProgresScreenIntelligence.findBestTargetNode(
                analysis, com.mealbooker.app.actions.MealKind.LUNCH.texts, screenHeight = dm.heightPixels
            )?.let { Pair(it.bounds.exactCenterX(), it.bounds.exactCenterY()) }
            CalibrationStore.KEY_MEAL_DINNER -> ProgresScreenIntelligence.findBestTargetNode(
                analysis, com.mealbooker.app.actions.MealKind.DINNER.texts, screenHeight = dm.heightPixels
            )?.let { Pair(it.bounds.exactCenterX(), it.bounds.exactCenterY()) }
            CalibrationStore.KEY_CONFIRM_BUTTON -> {
                analysis.nodes
                    .filter { sn ->
                        val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                        !lbl.contains("حجوزاتي") && !lbl.contains("bookings", ignoreCase = true) &&
                            Constants.CONFIRM_TEXTS.any { lbl.equals(it, ignoreCase = true) || lbl.contains(it, ignoreCase = true) } &&
                            sn.bounds.width() in 80..1020 && sn.bounds.height() in 35..260
                    }
                    .minByOrNull { it.area }
                    ?.let { Pair(it.bounds.exactCenterX(), it.bounds.exactCenterY()) }
            }
            else -> null
        }
    }

    private fun updateStepUI() {
        val step = steps[currentStepIndex]
        val lang = prefs.appLanguage

        val normalRow = panelView.findViewById<View>(R.id.normalButtonsRow)
        val btnSpecial = panelView.findViewById<Button>(R.id.btnSpecialAction)
        normalRow.visibility = View.VISIBLE
        btnSpecial.visibility = View.GONE

        val ringView = panelView.findViewById<CalibrationRingView>(R.id.calibrationRingView)
        val tvStepBadge = panelView.findViewById<TextView>(R.id.tvStepBadge)
        val tvStepTitle = panelView.findViewById<TextView>(R.id.tvStepTitle)
        val tvInstructionDesc = panelView.findViewById<TextView>(R.id.tvInstructionDesc)
        val tvMarkerLabel = markerView.findViewById<TextView>(R.id.tvMarkerLabel)
        val btnPrev = panelView.findViewById<Button>(R.id.btnPrevStep)
        val btnSkip = panelView.findViewById<Button>(R.id.btnSkipStep)
        val btnNext = panelView.findViewById<Button>(R.id.btnNextStep)

        if (isDeferredAppLockPrompt) {
            applyAdaptivePanelPosition(ProgresScreen.BOOKING_PAGE)
            btnPrev.visibility = View.GONE
            btnSkip.visibility = View.VISIBLE
            btnSkip.text = when (lang) {
                "fr" -> "Ignorer"
                "en" -> "Skip"
                else -> "تخطي"
            }
            btnNext.text = when (lang) {
                "fr" -> "Relancer ✓"
                "en" -> "Restart ✓"
                else -> "إعادة الفتح ✓"
            }
            ringView.setProgress(steps.size, steps.size)
            tvStepTitle.text = T(
                "الخطوة الأخيرة: قفل التطبيق",
                "Final Step: App Lock Screen",
                "Dernière étape : Verrouillage"
            ).get(lang)
            tvInstructionDesc.text = T(
                "لم تظهر شاشة الدخول بكلمة المرور سابقاً. عند الضغط على إعادة الفتح سيتم إغلاق بروقرس وإعادة فتحه لتحديدها.",
                "The 'Log in with password' screen didn't appear earlier. Tap Restart to close & reopen PROGRES so you can mark it.",
                "L'écran de verrouillage n'est pas apparu. Appuyez sur Relancer pour fermer et rouvrir PROGRES afin de le marquer."
            ).get(lang)
            markerView.visibility = View.GONE
            return
        }

        applyAdaptivePanelPosition(step.expectedScreen)

        // Compute user-facing step number: if App Lock wasn't shown at the start (!didRecordAppLock),
        // Login starts at 1/17 .. Exit Reservations is 16/17, and Deferred App Lock at the end is 17/17!
        val displayRingStep = when {
            isDeferredAppLockCapture -> steps.size
            currentStepIndex == 0 -> 1
            !didRecordAppLock -> currentStepIndex
            else -> currentStepIndex + 1
        }
        val canGoPrev = !isDeferredAppLockCapture && !step.noPrev && displayRingStep > 1
        btnPrev.visibility = if (canGoPrev) View.VISIBLE else View.GONE
        btnSkip.visibility = if (step.noSkip && !isDeferredAppLockCapture) View.GONE else View.VISIBLE

        btnPrev.text = when (lang) {
            "fr" -> "« Préc."
            "en" -> "« Prev"
            else -> "« السابق"
        }
        btnSkip.text = when (lang) {
            "fr" -> "Ignorer"
            "en" -> "Skip"
            else -> "تخطي"
        }
        val isFinalButton = isDeferredAppLockCapture || (currentStepIndex == steps.lastIndex && didRecordAppLock)
        btnNext.text = when (lang) {
            "fr" -> if (isFinalButton) "Terminer ✓" else "Suivant ✓"
            "en" -> if (isFinalButton) "Finish ✓" else "Next ✓"
            else -> if (isFinalButton) "إنهاء ✓" else "التالي ✓"
        }

        ringView.setProgress(displayRingStep, steps.size)

        tvStepBadge.text = when (lang) {
            "fr" -> "Étape $displayRingStep/${steps.size}"
            "en" -> "Step $displayRingStep/${steps.size}"
            else -> "خطوة $displayRingStep من ${steps.size}"
        }
        // Show the crisp step name directly as the Style #18 tooltip title (without raw brackets)
        val cleanTitle = step.badge.get(lang).replace(Regex("""^\[\s*[^\]]+\s*\]\s*"""), "")
        tvStepTitle.text = cleanTitle.ifBlank { T("تسجيل الإجراءات", "Action Recorder", "Enregistrement").get(lang) }
        tvInstructionDesc.text = step.desc.get(lang)
        tvMarkerLabel.text = step.badge.get(lang)

        if (step.noMarker) {
            markerView.visibility = View.GONE
            if (step.action == Action.HARVEST_LIST) {
                ProgresAccessibilityService.instance?.startHarvest()
            }
        } else {
            // Auto-snap crosshair directly onto the live UI element if detected, else saved/default point!
            val livePoint = resolveLiveMarkerPoint(step)
            val saved = calibrationStore.getPoint(step.key)
            val displayMetrics = resources.displayMetrics
            val targetX = livePoint?.first ?: saved?.x ?: (step.defaultX * displayMetrics.widthPixels / 1080f)
            val targetY = livePoint?.second ?: saved?.y ?: (step.defaultY * displayMetrics.heightPixels / 2400f)

            placeMarkerCenter(targetX, targetY)
            markerView.visibility = View.VISIBLE
            try {
                windowManager.updateViewLayout(markerView, markerParams)
            } catch (_: Exception) {}
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isRecordingActive = false
        handler.removeCallbacksAndMessages(null)
        ProgresAccessibilityService.instance?.stopHarvest()
        if (::panelView.isInitialized) {
            try { windowManager.removeView(panelView) } catch (_: Exception) {}
        }
        if (::markerView.isInitialized) {
            try { windowManager.removeView(markerView) } catch (_: Exception) {}
        }
    }
}
