package com.mealbooker.app

object Constants {
    const val TARGET_PACKAGE = "app.progres.webetu"
    const val TARGET_MAIN_ACTIVITY = "app.progres.webetu.MainActivity"

    // Text identifiers supporting Arabic, French and English
    val LOGIN_BUTTON_TEXTS = listOf("تسجيل الدخول", "دخول", "LOGIN", "Login", "Connexion", "Se connecter")
    val USERNAME_HINTS = listOf("ادخل رقم التسجيل", "رقم التسجيل", "Registration number", "Numéro d'inscription", "identifiant", "matricule")
    val PASSWORD_HINTS = listOf("ادخل كلمة المرور", "كلمة المرور", "Password", "Mot de passe")
    val TWO_FA_TITLES = listOf("المصادقة الثنائية", "Two-Factor Authentication", "Double authentification", "2FA")
    val TWO_FA_LATER_TEXTS = listOf(
        "لاحقاً", "لاحقا", "تخطي", "ليس الآن", "ليس الان", "إلغاء",
        "Later", "Skip", "Not now", "Cancel",
        "Plus tard", "Passer", "Ignorer", "Pas maintenant"
    )
    val SERVICES_CARD_TEXTS = listOf("خدمات جامعية", "Services universitaires", "University Services", "University services")
    val MEALS_CARD_TEXTS = listOf("الإطعام", "الاطعام", "Restauration", "Meals", "Catering")
    val RESTAURANT_TEXTS = listOf("اختر مطعم", "اختر مطعماً", "Choose restaurant", "Choisir un restaurant", "المطعم", "مطعم", "Restaurant")
    val CONFIRM_TEXTS = listOf("تأكيد", "تأكيد الحجز", "Confirm", "Valider", "Confirmer")
    val MY_BOOKINGS_TEXTS = listOf("عرض حجوزاتي", "حجوزاتي", "Voir mes réservations", "Mes réservations", "View My Reservations", "My Reservations", "View my bookings", "My bookings")
    val BOOKING_PAGE_TEXTS = listOf("اختر تاريخاً", "اختر تاريخا", "الوجبة", "Choix de date", "Repas", "Meals")
    val APP_LOCK_TEXTS = listOf(
        "التطبيق مقفل", "افتح القفل", "إعادة المحاولة",
        "App locked", "Unlock with", "Try again",
        "Application verrouillée", "Déverrouiller"
    )
    val LOGIN_WITH_PASSWORD_TEXTS = listOf(
        "تسجيل الدخول بكلمة المرور", "كلمة المرور",
        "Log in with password", "Login with password", "Use password",
        "Se connecter avec mot de passe", "Mot de passe"
    )
    val MY_BOOKINGS_PAGE_TEXTS = listOf("حجوزاتي", "مؤكد", "Mes réservations", "My Reservations", "My bookings", "Confirmed", "Confirmé")

    // Legacy single constants for fallback
    const val TXT_LOGIN_TITLE = "بوابة الطالب"
    const val TXT_USERNAME_HINT = "ادخل رقم التسجيل"
    const val TXT_PASSWORD_HINT = "ادخل كلمة المرور"
    const val TXT_LOGIN_BUTTON = "تسجيل الدخول"
    const val TXT_2FA_TITLE = "المصادقة الثنائية"
    const val TXT_2FA_LATER = "لاحقاً"
    const val TXT_SERVICES_CARD = "خدمات جامعية"
    const val TXT_MEALS_CARD = "الإطعام"
    const val TXT_MEALS_SUB = "قائمة الطعام، الحجز"
    const val TXT_CHOOSE_DATE = "اختر تاريخاً"
    const val TXT_RESTAURANT = "المطعم"
    const val TXT_CHOOSE_RESTAURANT = "اختر مطعم"
    const val TXT_MEAL_SECTION = "الوجبة"
    const val TXT_BREAKFAST = "فطور الصباح"
    const val TXT_LUNCH = "الغداء"
    const val TXT_DINNER = "العشاء"
    const val TXT_CONFIRM_BUTTON = "تأكيد"
    const val TXT_MY_BOOKINGS = "عرض حجوزاتي"

    // Arabic day names as displayed in the app
    val ARABIC_DAYS = listOf(
        "أحد",     // Sunday
        "إثنين",   // Monday
        "ثلاثاء",  // Tuesday
        "أربعاء",  // Wednesday
        "خميس",   // Thursday
        "جمعة",    // Friday
        "سبت"      // Saturday
    )

    // Common university restaurants
    val SAMPLE_RESTAURANTS = listOf(
        "الإقامة الجامعية زواغي سليمان 02",
        "الإقامة الجامعية محمد الصديق بن يحي",
        "الإقامة الجامعية 1000 سرير علي منجلي 05",
        "الاقامة الجامعية عين الباي 15",
        "المطعم المركزي، كلية الشريعة والاقتصاد"
    )

    const val CHANNEL_ID_BOOKING = "meal_booking_channel"
    const val CHANNEL_ID_SILENT_STATUS = "meal_silent_status_channel"
    const val NOTIFICATION_ID_STATUS = 1001
    const val NOTIFICATION_ID_MISMATCH_BASE = 2000
}
