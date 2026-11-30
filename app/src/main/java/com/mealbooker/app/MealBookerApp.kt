package com.mealbooker.app

import android.app.Application
import com.mealbooker.app.service.BookingScheduler

class MealBookerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        BookingScheduler.scheduleDailyBooking(this)
    }
}
