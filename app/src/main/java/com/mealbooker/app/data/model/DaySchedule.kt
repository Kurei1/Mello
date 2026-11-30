package com.mealbooker.app.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "day_schedule")
data class DaySchedule(
    @PrimaryKey
    val dayOfWeek: Int, // 1 = Sunday, 2 = Monday, ..., 7 = Saturday (Calendar.DAY_OF_WEEK)
    val dayNameEn: String,
    val dayNameAr: String,
    val bookBreakfast: Boolean = false,
    val bookLunch: Boolean = true,
    val bookDinner: Boolean = false,
    val breakfastRestaurant: String? = null,
    val lunchRestaurant: String? = null,
    val dinnerRestaurant: String? = null,
    val customRestaurant: String? = null
)
