package com.mealbooker.app.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "booking_logs")
data class BookingLog(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val targetDate: String,
    val mealType: String,
    val restaurant: String,
    val status: String, // "SUCCESS", "FAILED", "SKIPPED"
    val details: String
)
