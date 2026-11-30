package com.mealbooker.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mealbooker.app.data.model.BookingLog
import com.mealbooker.app.data.model.DaySchedule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Calendar

@Database(entities = [DaySchedule::class, BookingLog::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun mealDao(): MealDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "meal_booker.db"
                )
                .fallbackToDestructiveMigration()
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        CoroutineScope(Dispatchers.IO).launch {
                            val defaultSchedules = listOf(
                                DaySchedule(Calendar.SUNDAY, "Sunday", "أحد", bookLunch = true),
                                DaySchedule(Calendar.MONDAY, "Monday", "إثنين", bookLunch = true),
                                DaySchedule(Calendar.TUESDAY, "Tuesday", "ثلاثاء", bookLunch = true),
                                DaySchedule(Calendar.WEDNESDAY, "Wednesday", "أربعاء", bookLunch = true),
                                DaySchedule(Calendar.THURSDAY, "Thursday", "خميس", bookLunch = true),
                                DaySchedule(Calendar.FRIDAY, "Friday", "جمعة", bookLunch = false),
                                DaySchedule(Calendar.SATURDAY, "Saturday", "سبت", bookLunch = false)
                            )
                            INSTANCE?.mealDao()?.insertAllSchedules(defaultSchedules)
                        }
                    }
                }).build()
                INSTANCE = instance
                instance
            }
        }
    }
}
