package com.mealbooker.app.service

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.mealbooker.app.Constants
import java.util.Locale

enum class ProgresPopupKind {
    NONE,
    BOOKING_SUCCESS,
    ALREADY_BOOKED,
    MISSING_FIELDS,
    SESSION_EXPIRED,
    NETWORK_ERROR,
    EXIT_CONFIRM,
    ERROR_OR_INFO
}

data class ScannedNode(
    val node: AccessibilityNodeInfo,
    val rawText: String,
    val contentDesc: String,
    val hintText: String,
    val combinedText: String,
    val className: String,
    val bounds: Rect,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val isScrollable: Boolean
) {
    val area: Long
        get() = bounds.width().coerceAtLeast(0).toLong() * bounds.height().coerceAtLeast(0).toLong()
}

internal data class NodeSnapshot(
    val rawText: String,
    val contentDesc: String = "",
    val hintText: String = "",
    val className: String = "",
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 400,
    val bottom: Int = 100,
    val isEditable: Boolean = false
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

data class ScreenAnalysis(
    val screen: ProgresScreen,
    val popupKind: ProgresPopupKind = ProgresPopupKind.NONE,
    val isRestaurantPickerOpen: Boolean = false,
    val isMyBookingsEmptyState: Boolean = false,
    val isTicketDetailSheetOpen: Boolean = false,
    val editableCount: Int = 0,
    val progressBarCount: Int = 0,
    val allLines: List<String> = emptyList(),
    val nodes: List<ScannedNode> = emptyList(),
    val confidenceReason: String = ""
) {
    fun screenBadgeAr(): String = when {
        popupKind == ProgresPopupKind.BOOKING_SUCCESS -> "نافذة تأكيد الحجز"
        popupKind == ProgresPopupKind.ALREADY_BOOKED -> "محجوز مسبقاً"
        popupKind == ProgresPopupKind.MISSING_FIELDS -> "تنبيه حقول ناقصة"
        popupKind == ProgresPopupKind.SESSION_EXPIRED -> "انتهت الجلسة"
        popupKind == ProgresPopupKind.NETWORK_ERROR -> "خطأ في الشبكة"
        popupKind == ProgresPopupKind.EXIT_CONFIRM -> "إلغاء الخروج..."
        popupKind == ProgresPopupKind.ERROR_OR_INFO -> "نافذة تنبيه"
        isRestaurantPickerOpen -> "قائمة المطاعم"
        screen == ProgresScreen.APP_LOCKED -> "شاشة القفل"
        screen == ProgresScreen.LOGIN -> "تسجيل الدخول"
        screen == ProgresScreen.TWO_FA_CODE -> "رمز التحقق بخطوتين"
        screen == ProgresScreen.TWO_FA -> "المصادقة الثنائية"
        screen == ProgresScreen.PORTAL_HOME -> "الرئيسية"
        screen == ProgresScreen.SERVICES_MENU -> "الخدمات الجامعية"
        screen == ProgresScreen.BOOKING_PAGE -> "صفحة الحجز"
        screen == ProgresScreen.MY_BOOKINGS -> "حجوزاتي"
        screen == ProgresScreen.OTHER_TAB -> "العودة للرئيسية..."
        screen == ProgresScreen.LOADING -> "جاري التحميل..."
        screen == ProgresScreen.NOT_IN_PROGRES -> "خارج بروقرس"
        else -> "جاري الفحص..."
    }
}

/**
 * Deep, structure-aware Screen Reader & Classifier tailored specifically for PROGRES (Flutter Webetu).
 *
 * Key upgrades over naive text matching:
 * 1. Reads BOTH `node.text`, `node.contentDescription` (critical for Flutter Semantics!), and `node.hintText`.
 * 2. Splits merged multiline Flutter Semantics descriptions into clean lines so neither screen
 *    classification nor on-screen ticket reading misses merged cards/buttons.
 * 3. Evaluates screens using structural signals (EditText count, ProgressBar presence, scrollable
 *    modals, ticket codes `UN...`, popup buttons, button vs header disambiguation).
 * 4. Checks `TWO_FA` BEFORE `LOGIN` so 2FA security descriptions containing "تسجيل الدخول" never
 *    misclassify the 2FA screen as Login.
 * 5. Scores interactive targets by smallest leaf bounds + region preference so taps hit the real
 *    button instead of a giant merged Flutter container.
 */
object ProgresScreenIntelligence {

    private val TICKET_CODE_REGEX = Regex("""\bUN[A-Z0-9]{8,}\b""")

    private val POPUP_OK_BUTTONS = listOf(
        "OK", "Ok", "ok", "حسناً", "حسنا", "موافق", "إغلاق", "اغلاق", "Fermer", "D'accord"
    )
    // Known on-screen UI labels shown in PROGRES (app.progres.webetu) in AR / FR / EN
    private val POPUP_SUCCESS_TEXTS = listOf(
        "تم الحجز بنجاح", "حجز مؤكد", "حجوزات مؤكدة", "تم تأكيد الحجز", "تمت العملية بنجاح",
        "Réservation effectuée avec succès", "Réservation Confirmée", "Réservations confirmées",
        "Reservation successful", "Reservation Confirmed", "Reservations confirmed", "Booking confirmed"
    )
    private val POPUP_ALREADY_BOOKED_TEXTS = listOf(
        "لديك بالفعل حجز لهذه الوجبة",
        "Vous avez déjà une réservation pour ce repas",
        "You already have a reservation for this meal"
    )
    private val POPUP_MISSING_FIELDS_TEXTS = listOf(
        "يرجى ملء جميع الحقول", "ملء جميع الحقول", "يرجى اختيار وجبة",
        "Veuillez remplir tous les champs", "Please fill all fields"
    )
    private val POPUP_SESSION_EXPIRED_TEXTS = listOf(
        "انتهت صلاحية الجلسة", "الرجاء إعادة تسجيل الدخول", "انتهت صلاحية هذا التحقق",
        "Session expirée", "Session expired"
    )
    private val POPUP_NETWORK_ERROR_TEXTS = listOf(
        "خطأ في الشبكة", "Network Error", "problème réseau"
    )
    private val POPUP_EXIT_CONFIRM_TEXTS = listOf(
        "تريد  الخروج", "تريد الخروج", "تريد تسجيل الخروج",
        "Are you sure you want to exit", "Voulez-vous quitter"
    )
    private val POPUP_ERROR_TEXTS = listOf(
        "حدث خطأ", "خطأ في", "تعذر الاتصال", "رقم التسجيل أو كلمة المرور غير صحيحة",
        "تحديث متوفر", "نسخة جديدة من التطبيق متوفرة",
        "Une erreur", "Error occurred"
    )
    private val EMPTY_BOOKINGS_TEXTS = listOf(
        "لا توجد حجوزات", "لا يوجد حجوزات", "ليس لديك حجوزات", "لا توجد تذاكر", "قائمة الحجوزات فارغة",
        "Aucune réservation", "Aucun ticket", "No bookings", "No reservations"
    )
    private val NO_DATA_LIST_TEXTS = listOf(
        "no data found", "لا توجد بيانات", "البيانات غير متوفرة في الوقت الحالي",
        "aucune donnée", "aucune donnée disponible", "القائمة فارغة"
    )
    private val TWO_FA_STRONG_MARKERS = listOf(
        "المصادقة الثنائية", "تفعيل المصادقة الثنائية", "ثنائية العوامل", "تحمي حسابك",
        "Two-factor authentication", "Two-factor verification", "2FA protects your account",
        "Double authentification", "Authentification à deux facteurs"
    )
    private val TWO_FA_CODE_VERIFY_BTN_MARKERS = listOf(
        "التحقق من الرمز",
        "Vérifier le code",
        "Verify code"
    )
    private val TWO_FA_CODE_TITLE_MARKERS = listOf(
        "التحقق بخطوتين",
        "Vérification en deux étapes",
        "Two-factor verification"
    )
    private val TWO_FA_SETUP_ONLY_MARKERS = listOf(
        "تفعيل المصادقة الثنائية", "Google Authenticator", "Authy",
        "امسح رمز الاستجابة السريعة", "أدخل هذا الرمز يدوياً", "أدخل الرمز المُنشأ للتأكيد",
        "Enable Two-Factor", "Enable two-factor", "Scan this QR",
        "Activer la double authentification", "Activer l'authentification", "Scannez ce code QR"
    )
    private val APP_LOCK_EXACT_MARKERS = listOf(
        "التطبيق مقفل", "افتح القفل ببصمتك", "افتح القفل للمتابعة",
        "App locked", "Unlock to continue", "Unlock with your fingerprint",
        "Sign in with password instead", "Application verrouillée"
    )
    private val TICKET_DETAIL_MARKERS = listOf(
        "رمز الاستجابة", "QR Code", "تفاصيل التذكرة"
    )
    private val PORTAL_HOME_CARD_EXACT_TITLES = listOf(
        "خدمات جامعية", "Services universitaires", "University Services", "University services"
    )
    private val PORTAL_HOME_CARD_SUBTITLES = listOf(
        "الوصول إلى جميع الخدمات الجامعية",
        "Access all university services",
        "Accéder à tous les services universitaires"
    )
    private val MY_BOOKINGS_HEADER_TITLES = listOf(
        "حجوزاتي", "Mes réservations", "Mes reservations", "My Reservations", "My bookings"
    )
    private val VIEW_MY_BOOKINGS_BUTTON_TEXTS = listOf(
        "عرض حجوزاتي", "Voir mes réservations", "View My Reservations", "View my bookings"
    )

    fun analyze(
        primaryRoot: AccessibilityNodeInfo?,
        windows: List<AccessibilityWindowInfo> = emptyList()
    ): ScreenAnalysis {
        val roots = LinkedHashSet<AccessibilityNodeInfo>()
        var primaryIsLarge = false
        var primaryLayer = Int.MIN_VALUE
        if (primaryRoot != null && primaryRoot.packageName?.toString() == Constants.TARGET_PACKAGE) {
            val primaryBounds = Rect()
            primaryRoot.getBoundsInScreen(primaryBounds)
            primaryIsLarge = primaryBounds.width() >= 600 && primaryBounds.height() >= 1200
            primaryLayer = windows.firstOrNull { w ->
                val r = w.root
                r != null && (r == primaryRoot || (w.isFocused && r.packageName?.toString() == Constants.TARGET_PACKAGE))
            }?.layer ?: Int.MIN_VALUE
            roots.add(primaryRoot)
        }
        for (w in windows) {
            val r = w.root ?: continue
            if (r.packageName?.toString() != Constants.TARGET_PACKAGE) continue
            val isAbovePrimary = primaryLayer != Int.MIN_VALUE && w.layer > primaryLayer
            val isPopupWindow = w.type != AccessibilityWindowInfo.TYPE_APPLICATION
            if (!primaryIsLarge || isAbovePrimary || isPopupWindow) {
                roots.add(r)
            }
        }

        if (roots.isEmpty()) {
            return ScreenAnalysis(
                screen = ProgresScreen.NOT_IN_PROGRES,
                confidenceReason = "no_progres_window"
            )
        }

        val scannedNodes = ArrayList<ScannedNode>(128)
        for (r in roots) {
            collectNodesRecursive(r, scannedNodes, depth = 0)
        }

        val snapshots = scannedNodes.map { sn ->
            NodeSnapshot(
                rawText = sn.rawText,
                contentDesc = sn.contentDesc,
                hintText = sn.hintText,
                className = sn.className,
                left = sn.bounds.left,
                top = sn.bounds.top,
                right = sn.bounds.right,
                bottom = sn.bounds.bottom,
                isEditable = sn.isEditable
            )
        }
        return analyzeSnapshots(snapshots, scannedNodes)
    }

    internal fun analyzeSnapshots(
        snapshots: List<NodeSnapshot>,
        scannedNodes: List<ScannedNode> = emptyList()
    ): ScreenAnalysis {
        // Preserve EXACT ordered lines (NO Set deduplication!) so repeated meal names ("الغداء"),
        // restaurant names, and "مؤكد" badges across multiple tickets on MY_BOOKINGS are NEVER dropped!
        val orderedLines = ArrayList<String>(128)
        val hintLines = ArrayList<String>(16)
        var editableCount = 0
        var progressBarCount = 0

        for (sn in snapshots) {
            if (sn.isEditable || sn.className.contains("EditText", ignoreCase = true)) {
                editableCount++
            }
            if (sn.className.contains("ProgressBar", ignoreCase = true) ||
                sn.className.contains("CircularProgress", ignoreCase = true)
            ) {
                progressBarCount++
            }
            // Emit primary label once per node (prefer rawText, else contentDesc) so Flutter nodes
            // that mirror text into contentDescription never duplicate lines inside a single ticket.
            val primaryLabel = sn.rawText.ifBlank { sn.contentDesc }
            addSplitLines(primaryLabel, orderedLines)
            if (sn.hintText.isNotBlank() && sn.hintText != primaryLabel) {
                addSplitLines(sn.hintText, hintLines)
            }
        }

        val allLines = orderedLines
        val matchLines = if (hintLines.isEmpty()) orderedLines else orderedLines + hintLines

        // Helper matchers over all extracted lines (including EditText hints for Login detection)
        fun hasAnyExact(targets: List<String>): Boolean =
            matchLines.any { line -> targets.any { t -> line.equals(t, ignoreCase = true) } }

        fun hasAnySubstr(targets: List<String>): Boolean =
            matchLines.any { line -> targets.any { t -> line.contains(t, ignoreCase = true) } }

        // 1. Detect modal popup kind (can sit on top of BOOKING_PAGE or MY_BOOKINGS)
        val hasPopupButton = snapshots.any { sn ->
            val label = sn.rawText.ifBlank { sn.contentDesc }.trim()
            POPUP_OK_BUTTONS.any { ok -> label.equals(ok, ignoreCase = true) } &&
                sn.width in 40..900 && sn.height in 30..320
        }
        val popupKind = when {
            hasAnySubstr(POPUP_EXIT_CONFIRM_TEXTS) -> ProgresPopupKind.EXIT_CONFIRM
            hasAnySubstr(POPUP_SESSION_EXPIRED_TEXTS) -> ProgresPopupKind.SESSION_EXPIRED
            hasAnySubstr(POPUP_ALREADY_BOOKED_TEXTS) -> ProgresPopupKind.ALREADY_BOOKED
            hasAnySubstr(POPUP_MISSING_FIELDS_TEXTS) -> ProgresPopupKind.MISSING_FIELDS
            hasAnySubstr(POPUP_SUCCESS_TEXTS) -> ProgresPopupKind.BOOKING_SUCCESS
            hasAnySubstr(POPUP_NETWORK_ERROR_TEXTS) -> ProgresPopupKind.NETWORK_ERROR
            hasPopupButton && hasAnySubstr(POPUP_ERROR_TEXTS) -> ProgresPopupKind.ERROR_OR_INFO
            else -> ProgresPopupKind.NONE
        }

        // 2. App Lock Screen ("التطبيق مقفل" / "افتح القفل ببصمتك..." / "App locked")
        if ((hasAnySubstr(Constants.APP_LOCK_TEXTS) || hasAnySubstr(APP_LOCK_EXACT_MARKERS)) && editableCount == 0) {
            return ScreenAnalysis(
                screen = ProgresScreen.APP_LOCKED,
                popupKind = popupKind,
                editableCount = editableCount,
                progressBarCount = progressBarCount,
                allLines = allLines,
                nodes = scannedNodes,
                confidenceReason = "app_lock_markers"
            )
        }

        // 3a. Active 2FA Verification Code Entry Screen — must be checked BEFORE 2FA setup prompt & Login!
        // Note: "لصق الرمز" ("Paste code") appears on both the 2FA setup prompt and the 2FA code-entry screen, so never use it here.
        val hasTwoFaSkipBtn = hasAnyExact(Constants.TWO_FA_LATER_TEXTS) ||
            snapshots.any { sn ->
                val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                Constants.TWO_FA_LATER_TEXTS.any { t -> lbl.equals(t, ignoreCase = true) || lbl.contains(t, ignoreCase = true) } &&
                    sn.height in 24..280
            }
        val hasTwoFaSetupMarkers = hasAnySubstr(TWO_FA_SETUP_ONLY_MARKERS)
        val isTwoFaSetupScreen = hasTwoFaSkipBtn || hasTwoFaSetupMarkers
        val hasTwoFaCodeVerifyBtn = hasAnySubstr(TWO_FA_CODE_VERIFY_BTN_MARKERS)
        val hasTwoFaCodeTitle = hasAnySubstr(TWO_FA_CODE_TITLE_MARKERS)
        if (!isTwoFaSetupScreen && (hasTwoFaCodeVerifyBtn || hasTwoFaCodeTitle)) {
            return ScreenAnalysis(
                screen = ProgresScreen.TWO_FA_CODE,
                popupKind = popupKind,
                editableCount = editableCount,
                progressBarCount = progressBarCount,
                allLines = allLines,
                nodes = scannedNodes,
                confidenceReason = if (hasTwoFaCodeVerifyBtn) "two_fa_code_verify_btn" else "two_fa_code_title"
            )
        }

        // 3b. Optional 2FA Setup Prompt ("Later" / "لاحقاً") — MUST be evaluated BEFORE Login!
        // Why: 2FA explanatory text often mentions "تسجيل الدخول", which previously tricked Login detection.
        val hasTwoFaHeader = hasAnySubstr(TWO_FA_STRONG_MARKERS) || hasAnySubstr(Constants.TWO_FA_TITLES)
        val hasUsernameHint = hasAnySubstr(Constants.USERNAME_HINTS)
        if (hasTwoFaHeader || (hasTwoFaSkipBtn && !hasUsernameHint && editableCount < 2 && !hasAnySubstr(Constants.BOOKING_PAGE_TEXTS))) {
            return ScreenAnalysis(
                screen = ProgresScreen.TWO_FA,
                popupKind = popupKind,
                editableCount = editableCount,
                progressBarCount = progressBarCount,
                allLines = allLines,
                nodes = scannedNodes,
                confidenceReason = if (hasTwoFaHeader) "two_fa_header" else "two_fa_skip_btn"
            )
        }

        // 4. Login Screen — requires actual input fields or registration/password hints (not stray "دخول" substring!)
        val strictLoginBtnTexts = listOf("تسجيل الدخول", "LOGIN", "Login", "Se connecter", "Connexion")
        val hasStrictLoginBtn = hasAnyExact(strictLoginBtnTexts) || hasAnySubstr(listOf("تسجيل الدخول", "Se connecter"))
        val hasPasswordHint = hasAnySubstr(Constants.PASSWORD_HINTS)
        if ((editableCount >= 1 && (hasStrictLoginBtn || hasUsernameHint || hasPasswordHint)) ||
            (hasUsernameHint && hasPasswordHint)
        ) {
            return ScreenAnalysis(
                screen = ProgresScreen.LOGIN,
                popupKind = popupKind,
                editableCount = editableCount,
                progressBarCount = progressBarCount,
                allLines = allLines,
                nodes = scannedNodes,
                confidenceReason = "login_inputs_and_cta"
            )
        }

        // 5. Distinguish BOOKING_PAGE vs MY_BOOKINGS vs RESTAURANT_PICKER
        val hasChooseDate = hasAnySubstr(listOf("اختر تاريخاً", "اختر تاريخا", "Choose a date", "Choose date", "Choisir une date", "Choix de date"))
        val hasMealSection = hasAnyExact(listOf("الوجبة", "Repas", "Meal")) ||
            (hasAnySubstr(listOf("فطور الصباح", "Petit-déjeuner", "Petit déjeuner", "Breakfast")) &&
                hasAnySubstr(listOf("الغداء", "Déjeuner", "Lunch")) &&
                hasAnySubstr(listOf("العشاء", "Dîner", "Dinner")))
        val hasConfirmBtn = hasAnyExact(Constants.CONFIRM_TEXTS) ||
            snapshots.any { sn ->
                val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
                Constants.CONFIRM_TEXTS.any { c -> lbl.equals(c, ignoreCase = true) }
            }
        val hasViewMyBookingsBtn = hasAnySubstr(VIEW_MY_BOOKINGS_BUTTON_TEXTS)

        val hasBookingForm = hasChooseDate || (hasMealSection && hasConfirmBtn) || (hasChooseDate && hasViewMyBookingsBtn)

        val hasTicketCode = allLines.any { TICKET_CODE_REGEX.containsMatchIn(it) }
        val hasConfirmedBadge = hasAnyExact(listOf("مؤكد", "Confirmed", "Confirmé"))
        val isEmptyBookings = !hasTicketCode && hasAnySubstr(EMPTY_BOOKINGS_TEXTS)
        // Header "حجوزاتي" WITHOUT "عرض حجوزاتي" (since "عرض حجوزاتي" is the button on BOOKING_PAGE!)
        val hasStandaloneMyBookingsTitle = allLines.any { line ->
            val trimmed = line.trim()
            MY_BOOKINGS_HEADER_TITLES.any { title -> trimmed.equals(title, ignoreCase = true) }
        }
        val isTicketDetailOpen = !hasStandaloneMyBookingsTitle &&
            hasAnySubstr(TICKET_DETAIL_MARKERS) &&
            (hasTicketCode || hasConfirmedBadge)

        // Portal Home guard: MY_BOOKINGS NEVER shows the Portal Home services card or bottom tab bar.
        // Never use bare substring "الخدمات الجامعية" / "Services" because ticket directorate lines contain it!
        val hasBottomTabBar = hasAnyExact(listOf("الرئيسية", "Home", "Accueil")) &&
            hasAnyExact(listOf("بطاقتي", "بطاقاتي", "My Card", "My Cards", "Ma carte", "Mes cartes", "حسابي", "Profile", "My Profile", "Profil", "Mon Profil", "Mon Profile"))
        val hasPortalHomeCard = hasAnyExact(PORTAL_HOME_CARD_EXACT_TITLES) || hasAnySubstr(PORTAL_HOME_CARD_SUBTITLES)
        val hasPortalHomeMarkers = hasBottomTabBar || hasPortalHomeCard

        val hasTopMyBookingsHeader = snapshots.any { sn ->
            val lbl = sn.rawText.ifBlank { sn.contentDesc }.trim()
            MY_BOOKINGS_HEADER_TITLES.any { title -> lbl.equals(title, ignoreCase = true) } &&
                sn.top in 0..450
        }

        // Restaurant dropdown/sheet open detection:
        // Only evaluate when NOT clearly inside MY_BOOKINGS (since ticket cards also show residence names!)
        val hasNoDataList = hasAnySubstr(NO_DATA_LIST_TEXTS)
        val restaurantItemLikes = allLines.count { line ->
            line.contains("الإقامة الجامعية") || line.contains("الاقامة الجامعية") ||
                line.contains("المطعم المركزي") || line.contains("مطعم جامعي") ||
                line.contains("المجمع الجامعي") || line.contains("القطب الجامعي") ||
                line.contains("Résidence universitaire", ignoreCase = true) ||
                line.contains("Restaurant universitaire", ignoreCase = true) ||
                line.contains("Restaurant central", ignoreCase = true)
        }
        val isLikelyMyBookings = !hasPortalHomeMarkers &&
            (hasStandaloneMyBookingsTitle || hasTopMyBookingsHeader || hasTicketCode || hasConfirmedBadge || isEmptyBookings)
        val isRestaurantPickerOpen = !isLikelyMyBookings && (hasNoDataList || restaurantItemLikes >= 2)

        // Check MY_BOOKINGS first when booking form & portal home are NOT present
        if (!hasPortalHomeMarkers && !hasBookingForm && (hasStandaloneMyBookingsTitle || hasTicketCode || hasConfirmedBadge || isEmptyBookings)) {
            return ScreenAnalysis(
                screen = ProgresScreen.MY_BOOKINGS,
                popupKind = popupKind,
                isMyBookingsEmptyState = isEmptyBookings,
                isTicketDetailSheetOpen = isTicketDetailOpen,
                editableCount = editableCount,
                progressBarCount = progressBarCount,
                allLines = allLines,
                nodes = scannedNodes,
                confidenceReason = "my_bookings_dedicated"
            )
        }
        // If we see real UN ticket codes, empty-bookings message, or standalone top "حجوزاتي" header, MY_BOOKINGS wins!
        if (!hasPortalHomeMarkers && (hasTicketCode || isEmptyBookings || hasTopMyBookingsHeader)) {
            return ScreenAnalysis(
                screen = ProgresScreen.MY_BOOKINGS,
                popupKind = popupKind,
                isMyBookingsEmptyState = isEmptyBookings,
                isTicketDetailSheetOpen = isTicketDetailOpen,
                editableCount = editableCount,
                progressBarCount = progressBarCount,
                allLines = allLines,
                nodes = scannedNodes,
                confidenceReason = "my_bookings_top_or_tickets"
            )
        }

        if (hasBookingForm || isRestaurantPickerOpen) {
            return ScreenAnalysis(
                screen = ProgresScreen.BOOKING_PAGE,
                popupKind = popupKind,
                isRestaurantPickerOpen = isRestaurantPickerOpen,
                editableCount = editableCount,
                progressBarCount = progressBarCount,
                allLines = allLines,
                nodes = scannedNodes,
                confidenceReason = if (isRestaurantPickerOpen) "booking_page_picker_open" else "booking_form"
            )
        }

        // 6. Services Menu ("الإطعام" / "قائمة الطعام، الحجز")
        if (hasAnySubstr(Constants.MEALS_CARD_TEXTS) || hasAnySubstr(listOf(Constants.TXT_MEALS_SUB))) {
            return ScreenAnalysis(
                screen = ProgresScreen.SERVICES_MENU,
                popupKind = popupKind,
                editableCount = editableCount,
                progressBarCount = progressBarCount,
                allLines = allLines,
                nodes = scannedNodes,
                confidenceReason = "meals_service_card"
            )
        }

        // 7. Portal Home ("خدمات جامعية")
        if (hasPortalHomeCard) {
            return ScreenAnalysis(
                screen = ProgresScreen.PORTAL_HOME,
                popupKind = popupKind,
                editableCount = editableCount,
                progressBarCount = progressBarCount,
                allLines = allLines,
                nodes = scannedNodes,
                confidenceReason = "portal_home_services_card"
            )
        }

        // 7b. Other bottom-bar tabs (e.g. My Card / Profile) that show the Home tab ("الرئيسية" / "Home")
        val hasHomeTab = hasAnyExact(listOf("الرئيسية", "Home", "Accueil"))
        val hasOtherTabMarker = hasAnySubstr(
            listOf("بطاقتي", "بطاقاتي", "بطاقة الطالب", "حسابي", "My Profile", "Mon Profile", "My Card", "Mes cartes", "تاريخ الميلاد")
        )
        if (hasHomeTab && hasOtherTabMarker) {
            return ScreenAnalysis(
                screen = ProgresScreen.OTHER_TAB,
                popupKind = popupKind,
                editableCount = editableCount,
                progressBarCount = progressBarCount,
                allLines = allLines,
                nodes = scannedNodes,
                confidenceReason = "other_bottom_tab_with_home_nav"
            )
        }

        // 8. Loading / Transition state inside PROGRES (spinner visible or almost empty frame while route renders)
        if (progressBarCount > 0 || allLines.size <= 2) {
            return ScreenAnalysis(
                screen = ProgresScreen.LOADING,
                popupKind = popupKind,
                editableCount = editableCount,
                progressBarCount = progressBarCount,
                allLines = allLines,
                nodes = scannedNodes,
                confidenceReason = "loading_spinner_or_blank_transition"
            )
        }

        return ScreenAnalysis(
            screen = ProgresScreen.UNKNOWN,
            popupKind = popupKind,
            editableCount = editableCount,
            progressBarCount = progressBarCount,
            allLines = allLines,
            nodes = scannedNodes,
            confidenceReason = "unmatched_progres_screen"
        )
    }

    /**
     * Finds the most accurate clickable/leaf node matching any of [targets] across both `text` and
     * Flutter `contentDescription`, preferring button-sized nodes over huge merged parent containers.
     */
    fun findBestTargetNode(
        analysis: ScreenAnalysis,
        targets: List<String>,
        preferBottomHalf: Boolean = false,
        screenHeight: Int = 2400
    ): ScannedNode? {
        if (targets.isEmpty() || analysis.nodes.isEmpty()) return null

        val candidates = analysis.nodes.filter { sn ->
            if (sn.bounds.width() <= 8 || sn.bounds.height() <= 8) return@filter false
            val t = sn.rawText
            val cd = sn.contentDesc
            targets.any { query ->
                t.equals(query, ignoreCase = true) ||
                    cd.equals(query, ignoreCase = true) ||
                    t.contains(query, ignoreCase = true) ||
                    cd.contains(query, ignoreCase = true)
            }
        }
        if (candidates.isEmpty()) return null

        return candidates.minByOrNull { sn ->
            val label = sn.rawText.ifBlank { sn.contentDesc }.trim()
            val exactMatch = targets.any { label.equals(it, ignoreCase = true) }
            var score = sn.area / 100L // smaller leaf/button wins over full-screen merged container
            if (exactMatch) score -= 50_000L
            if (sn.isClickable) score -= 15_000L
            if (preferBottomHalf && sn.bounds.centerY() > screenHeight * 0.52f) {
                score -= 25_000L
            }
            score
        }
    }

    private fun addSplitLines(raw: String, out: MutableCollection<String>) {
        if (raw.isBlank()) return
        for (part in raw.split('\n', '\r')) {
            val trimmed = part.trim()
            if (trimmed.isNotBlank() && trimmed.any { it.isLetterOrDigit() }) {
                out.add(trimmed)
            }
        }
    }

    private fun collectNodesRecursive(
        node: AccessibilityNodeInfo,
        out: MutableList<ScannedNode>,
        depth: Int
    ) {
        if (depth > 40) return
        val rawText = node.text?.toString()?.trim().orEmpty()
        val contentDesc = node.contentDescription?.toString()?.trim().orEmpty()
        val hintText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString()?.trim().orEmpty()
        } else {
            ""
        }
        val cls = node.className?.toString().orEmpty()
        val bounds = Rect()
        node.getBoundsInScreen(bounds)

        val combined = buildString {
            if (rawText.isNotEmpty()) append(rawText)
            if (contentDesc.isNotEmpty() && contentDesc != rawText) {
                if (isNotEmpty()) append('\n')
                append(contentDesc)
            }
            if (hintText.isNotEmpty() && hintText != rawText) {
                if (isNotEmpty()) append('\n')
                append(hintText)
            }
        }

        if (combined.isNotEmpty() || node.isEditable || node.isClickable || node.isScrollable ||
            cls.contains("EditText", ignoreCase = true) || cls.contains("Progress", ignoreCase = true)
        ) {
            out.add(
                ScannedNode(
                    node = node,
                    rawText = rawText,
                    contentDesc = contentDesc,
                    hintText = hintText,
                    combinedText = combined,
                    className = cls,
                    bounds = bounds,
                    isClickable = node.isClickable,
                    isEditable = node.isEditable,
                    isScrollable = node.isScrollable
                )
            )
        }

        val childCount = node.childCount
        for (i in 0 until childCount) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            collectNodesRecursive(child, out, depth + 1)
        }
    }
}
