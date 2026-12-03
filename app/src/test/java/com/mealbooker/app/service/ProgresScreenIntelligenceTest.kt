package com.mealbooker.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgresScreenIntelligenceTest {

    private fun node(
        text: String,
        desc: String = "",
        hint: String = "",
        className: String = "android.view.View",
        top: Int = 500,
        bottom: Int = 580,
        right: Int = 500,
        editable: Boolean = false
    ) = NodeSnapshot(
        rawText = text,
        contentDesc = desc,
        hintText = hint,
        className = className,
        left = 40,
        top = top,
        right = right,
        bottom = bottom,
        isEditable = editable
    )

    @Test
    fun `detects APP_LOCKED only when no editable fields exist`() {
        val locked = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(node("التطبيق مقفل"), node("افتح القفل ببصمتك للمتابعة"))
        )
        assertEquals(ProgresScreen.APP_LOCKED, locked.screen)

        val lockedWithInput = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(
                node("التطبيق مقفل"),
                node("", hint = "رقم التسجيل", className = "android.widget.EditText", editable = true),
                node("تسجيل الدخول")
            )
        )
        assertEquals(ProgresScreen.LOGIN, lockedWithInput.screen)
    }

    @Test
    fun `distinguishes TWO_FA_CODE in AR FR EN from TWO_FA setup prompt`() {
        val codeAr = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(
                node("التحقق بخطوتين", top = 120, bottom = 180),
                node("لصق الرمز", top = 900, bottom = 950),
                node("التحقق من الرمز", top = 1100, bottom = 1220)
            )
        )
        assertEquals(ProgresScreen.TWO_FA_CODE, codeAr.screen)

        val codeFr = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(node("Vérification en deux étapes"), node("Vérifier le code"))
        )
        assertEquals(ProgresScreen.TWO_FA_CODE, codeFr.screen)

        val codeEn = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(node("Two-factor verification"), node("Verify code"))
        )
        assertEquals(ProgresScreen.TWO_FA_CODE, codeEn.screen)

        // Setup prompt shares "لصق الرمز" and mentions "تسجيل الدخول", yet must classify as TWO_FA (not TWO_FA_CODE or LOGIN)
        val setupAr = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(
                node("المصادقة الثنائية", top = 120, bottom = 180),
                node("تحمي حسابك عند تسجيل الدخول"),
                node("لصق الرمز", top = 800, bottom = 850),
                node("لاحقاً", top = 1500, bottom = 1600)
            )
        )
        assertEquals(ProgresScreen.TWO_FA, setupAr.screen)

        val setupFr = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(node("Activer la double authentification"), node("Plus tard", top = 1500, bottom = 1600))
        )
        assertEquals(ProgresScreen.TWO_FA, setupFr.screen)
    }

    @Test
    fun `detects LOGIN BOOKING_PAGE picker and MY_BOOKINGS states`() {
        val login = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(
                node("", hint = "ادخل رقم التسجيل", className = "android.widget.EditText", editable = true),
                node("", hint = "ادخل كلمة المرور", className = "android.widget.EditText", editable = true),
                node("تسجيل الدخول")
            )
        )
        assertEquals(ProgresScreen.LOGIN, login.screen)

        val booking = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(
                node("اختر تاريخاً"),
                node("الوجبة"),
                node("فطور الصباح"),
                node("الغداء"),
                node("العشاء"),
                node("تأكيد"),
                node("عرض حجوزاتي")
            )
        )
        assertEquals(ProgresScreen.BOOKING_PAGE, booking.screen)
        assertFalse(booking.isRestaurantPickerOpen)

        val pickerOpen = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(
                node("اختر تاريخاً"),
                node("الإقامة الجامعية عين الباي 15"),
                node("المطعم المركزي، كلية الشريعة")
            )
        )
        assertEquals(ProgresScreen.BOOKING_PAGE, pickerOpen.screen)
        assertTrue(pickerOpen.isRestaurantPickerOpen)

        val myBookings = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(
                node("حجوزاتي", top = 120, bottom = 190),
                node("UN202612030001\nالأحد 6 ديسمبر\nالغداء\nمؤكد")
            )
        )
        assertEquals(ProgresScreen.MY_BOOKINGS, myBookings.screen)
        assertFalse(myBookings.isMyBookingsEmptyState)
        assertFalse(myBookings.isTicketDetailSheetOpen)

        val emptyBookings = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(node("حجوزاتي", top = 120, bottom = 190), node("لا توجد حجوزات"))
        )
        assertEquals(ProgresScreen.MY_BOOKINGS, emptyBookings.screen)
        assertTrue(emptyBookings.isMyBookingsEmptyState)

        val detailSheet = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(node("تفاصيل التذكرة\nUN202612030001\nمؤكد"))
        )
        assertEquals(ProgresScreen.MY_BOOKINGS, detailSheet.screen)
        assertTrue(detailSheet.isTicketDetailSheetOpen)
    }

    @Test
    fun `detects navigation hubs loading state and modal popups`() {
        val servicesMenu = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(node("الإطعام"), node("قائمة الطعام، الحجز"))
        )
        assertEquals(ProgresScreen.SERVICES_MENU, servicesMenu.screen)

        val portalHome = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(node("خدمات جامعية"), node("الوصول إلى جميع الخدمات الجامعية"))
        )
        assertEquals(ProgresScreen.PORTAL_HOME, portalHome.screen)

        val otherTab = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(node("الرئيسية"), node("بطاقتي"), node("بطاقة الطالب"))
        )
        assertEquals(ProgresScreen.OTHER_TAB, otherTab.screen)

        val loading = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(node("", className = "android.widget.ProgressBar"))
        )
        assertEquals(ProgresScreen.LOADING, loading.screen)

        val successPopup = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(
                node("اختر تاريخاً"),
                node("تم الحجز بنجاح"),
                node("حسناً", right = 340)
            )
        )
        assertEquals(ProgresPopupKind.BOOKING_SUCCESS, successPopup.popupKind)

        val alreadyBookedPopup = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(node("لديك بالفعل حجز لهذه الوجبة"), node("OK", right = 340))
        )
        assertEquals(ProgresPopupKind.ALREADY_BOOKED, alreadyBookedPopup.popupKind)

        val sessionExpired = ProgresScreenIntelligence.analyzeSnapshots(
            listOf(node("Session expirée"), node("Fermer", right = 340))
        )
        assertEquals(ProgresPopupKind.SESSION_EXPIRED, sessionExpired.popupKind)
    }
}
