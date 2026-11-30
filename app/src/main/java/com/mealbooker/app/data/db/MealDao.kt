package com.mealbooker.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.mealbooker.app.data.model.BookingLog
import com.mealbooker.app.data.model.DaySchedule
import kotlinx.coroutines.flow.Flow

@Dao
interface MealDao {
    @Query("SELECT * FROM day_schedule ORDER BY dayOfWeek ASC")
    fun getAllSchedules(): Flow<List<DaySchedule>>

    @Query("SELECT * FROM day_schedule ORDER BY dayOfWeek ASC")
    suspend fun getAllSchedulesSync(): List<DaySchedule>

    @Query("SELECT * FROM day_schedule WHERE dayOfWeek = :dayOfWeek LIMIT 1")
    suspend fun getScheduleForDay(dayOfWeek: Int): DaySchedule?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateSchedule(schedule: DaySchedule)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllSchedules(schedules: List<DaySchedule>)

    @Query("SELECT * FROM booking_logs ORDER BY timestamp DESC LIMIT 100")
    fun getAllLogs(): Flow<List<BookingLog>>

    @Query("SELECT * FROM booking_logs WHERE status = 'SUCCESS' AND timestamp >= :sinceTimestamp")
    suspend fun getSuccessfulLogsSince(sinceTimestamp: Long): List<BookingLog>

    @Insert
    suspend fun insertLog(log: BookingLog)

    @Insert
    suspend fun insertLogs(logs: List<BookingLog>)

    @Transaction
    suspend fun replaceMirroredTickets(tickets: List<BookingLog>) {
        clearMirroredTickets()
        if (tickets.isNotEmpty()) {
            insertLogs(tickets)
        }
    }

    @Query("DELETE FROM booking_logs")
    suspend fun clearLogs()

    @Query("DELETE FROM booking_logs WHERE status = 'SUCCESS' AND details LIKE 'TICKET:%'")
    suspend fun clearMirroredTickets()

    @Query("DELETE FROM booking_logs WHERE id IN (:ids)")
    suspend fun deleteLogsByIds(ids: List<Long>)

    @Query("SELECT * FROM booking_logs WHERE status = 'SUCCESS' AND details LIKE 'TICKET:%'")
    suspend fun getMirroredTicketsSync(): List<BookingLog>

    @Query("UPDATE booking_logs SET restaurant = :newRestaurant WHERE status = 'SUCCESS' AND details LIKE 'TICKET:%' AND targetDate = :targetDate AND mealType = :mealType")
    suspend fun updateMirroredTicketRestaurant(targetDate: String, mealType: String, newRestaurant: String)
}
