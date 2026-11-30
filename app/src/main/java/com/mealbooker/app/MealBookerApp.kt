package com.mealbooker.app

import android.app.Application
import com.mealbooker.app.data.log.MelloLogger
import com.mealbooker.app.service.BookingScheduler

class MealBookerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MelloLogger.init(this)
        MelloLogger.installCrashHandler(this)
        BookingScheduler.scheduleDailyBooking(this)
    }
}
