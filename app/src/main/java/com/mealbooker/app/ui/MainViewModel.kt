package com.mealbooker.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mealbooker.app.actions.BookableDayInfo
import com.mealbooker.app.actions.BookingPlanner
import com.mealbooker.app.data.db.AppDatabase
import com.mealbooker.app.data.model.BookingLog
import com.mealbooker.app.data.model.DaySchedule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.Calendar

private val VM_ISO_DATE_REGEX = Regex("""(\d{4})-(\d{2})-(\d{2})""")
private val VM_DAY_NUM_REGEX = Regex("""\b(\d{1,2})\b""")
private val VM_ARABIC_MONTHS = mapOf(
    "جانفي" to 1, "يناير" to 1,
    "فيفري" to 2, "فبراير" to 2,
    "مارس" to 3,
    "أفريل" to 4, "إبريل" to 4, "أبريل" to 4,
    "ماي" to 5, "مايو" to 5,
    "جوان" to 6, "يونيو" to 6,
    "جويلية" to 7, "يوليو" to 7,
    "أوت" to 8, "أغسطس" to 8,
    "سبتمبر" to 9,
    "أكتوبر" to 10,
    "نوفمبر" to 11,
    "ديسمبر" to 12
)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val dao = AppDatabase.getDatabase(appContext).mealDao()

    val schedules: StateFlow<List<DaySchedule>> = dao.getAllSchedules()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val allLogs: StateFlow<List<BookingLog>> = dao.getAllLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val bookableByDow: StateFlow<Map<Int, BookableDayInfo>> = combine(schedules, allLogs) { s, l -> s to l }
        .debounce(80L)
        .mapLatest {
            BookingPlanner.getBookableDays(appContext).associateBy { it.dayOfWeek }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyMap())

    val activeTickets: StateFlow<List<BookingLog>> = allLogs
        .debounce(50L)
        .mapLatest { logs ->
            val mirrored = logs.filter { it.status == "SUCCESS" && it.details.startsWith("TICKET:") }
            val rawTickets = if (mirrored.isNotEmpty()) mirrored
            else logs.filter { it.status == "SUCCESS" && !it.mealType.contains("/") }

            val todayStart = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val active = mutableListOf<BookingLog>()
            val expiredIds = mutableListOf<Long>()
            for (t in rawTickets) {
                val cal = parseTicketCal(t.targetDate)
                if (cal != null && cal.before(todayStart)) {
                    expiredIds.add(t.id)
                } else {
                    active.add(t)
                }
            }
            if (expiredIds.isNotEmpty()) {
                viewModelScope.launch(Dispatchers.IO) {
                    dao.deleteLogsByIds(expiredIds)
                }
            }
            active
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    fun clearAllLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            dao.clearLogs()
        }
    }

    private fun parseTicketCal(rawDate: String): Calendar? {
        val today = Calendar.getInstance()
        val isoMatch = VM_ISO_DATE_REGEX.find(rawDate)
        if (isoMatch != null) {
            val y = isoMatch.groupValues[1].toIntOrNull() ?: return null
            val m = isoMatch.groupValues[2].toIntOrNull() ?: return null
            val d = isoMatch.groupValues[3].toIntOrNull() ?: return null
            return Calendar.getInstance().apply {
                set(y, m - 1, d, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }
        }
        val dayNum = VM_DAY_NUM_REGEX.find(rawDate)?.groupValues?.get(1)?.toIntOrNull()
        val monthNum = VM_ARABIC_MONTHS.entries.firstOrNull { rawDate.contains(it.key) }?.value
        if (dayNum != null && monthNum != null) {
            val curMonth = today.get(Calendar.MONTH) + 1
            var year = today.get(Calendar.YEAR)
            if (curMonth == 12 && monthNum == 1) year += 1
            else if (curMonth == 1 && monthNum == 12) year -= 1
            return Calendar.getInstance().apply {
                set(year, monthNum - 1, dayNum, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }
        }
        return null
    }
}
