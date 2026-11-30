package com.mealbooker.app.service

import android.content.Context
import android.content.SharedPreferences

data class ScreenPoint(val x: Float, val y: Float)

class CalibrationStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("mealbooker_calibration", Context.MODE_PRIVATE)

    var isCalibrated: Boolean
        get() = prefs.getBoolean("is_calibrated", false)
        set(v) = prefs.edit().putBoolean("is_calibrated", v).apply()

    fun savePoint(key: String, x: Float, y: Float) {
        prefs.edit().putFloat("${key}_x", x).putFloat("${key}_y", y).apply()
    }

    fun getPoint(key: String): ScreenPoint? {
        if (!prefs.contains("${key}_x")) return null
        return ScreenPoint(prefs.getFloat("${key}_x", 0f), prefs.getFloat("${key}_y", 0f))
    }

    // Cached dining halls parsed from PROGRES UI during calibration (kept in display order)
    var cachedRestaurants: Set<String>
        get() = prefs.getStringSet("cached_restaurants", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("cached_restaurants", v).apply()

    var cachedRestaurantsOrdered: List<String>
        get() {
            val raw = prefs.getString("cached_restaurants_ordered", null) ?: return cachedRestaurants.toList()
            return raw.split("\u0001").filter { it.isNotBlank() }
        }
        set(v) {
            prefs.edit()
                .putString("cached_restaurants_ordered", v.joinToString("\u0001"))
                .putStringSet("cached_restaurants", v.toSet())
                .apply()
        }

    fun clearCalibration() {
        prefs.edit().clear().apply()
    }

    companion object {
        const val KEY_LOCK_USE_PASSWORD = "lock_use_password"
        const val KEY_USERNAME_FIELD = "username_field"
        const val KEY_PASSWORD_FIELD = "password_field"
        const val KEY_LOGIN_BUTTON = "login_button"
        const val KEY_2FA_SKIP = "2fa_skip"
        const val KEY_SERVICES_CARD = "services_card"
        const val KEY_MEALS_CARD = "meals_card"
        const val KEY_DAY_CARD_1 = "day_card_1"
        const val KEY_DAY_CARD_2 = "day_card_2"
        const val KEY_DAY_CARD_3 = "day_card_3"
        const val KEY_RESTAURANT_DROPDOWN = "restaurant_dropdown"
        const val KEY_MEAL_BREAKFAST = "meal_breakfast"
        const val KEY_MEAL_LUNCH = "meal_lunch"
        const val KEY_MEAL_DINNER = "meal_dinner"
        const val KEY_CONFIRM_BUTTON = "confirm_button"
        const val KEY_MY_BOOKINGS = "my_bookings"
        const val KEY_EXIT_RESERVATIONS = "exit_reservations"
    }
}
