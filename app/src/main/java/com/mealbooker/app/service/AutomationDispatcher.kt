package com.mealbooker.app.service

import com.mealbooker.app.actions.BookingBatch

data class BookingToken(
    val id: String = java.util.UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val isAutoLoginOnly: Boolean = false,
    val isDryRunTest: Boolean = false,
    val isManualTrigger: Boolean = false,
    val bookAllAvailableDays: Boolean = false,
    val singleBatchOverride: BookingBatch? = null,
    val expiresAt: Long = System.currentTimeMillis() + 60000L // 60 seconds TTL
)

object AutomationDispatcher {
    @Volatile
    var activeToken: BookingToken? = null
        private set

    fun issueBookingToken(isManual: Boolean = false, bookAllAvailableDays: Boolean = false): BookingToken {
        val token = BookingToken(
            isAutoLoginOnly = false,
            isManualTrigger = isManual,
            bookAllAvailableDays = bookAllAvailableDays,
            expiresAt = System.currentTimeMillis() + 90000L
        )
        activeToken = token
        return token
    }

    fun issueAutoLoginToken(): BookingToken {
        val token = BookingToken(isAutoLoginOnly = true)
        activeToken = token
        return token
    }

    fun issueSingleMealBookingToken(batch: BookingBatch): BookingToken {
        val token = BookingToken(
            isAutoLoginOnly = false,
            isManualTrigger = true,
            singleBatchOverride = batch,
            expiresAt = System.currentTimeMillis() + 90000L
        )
        activeToken = token
        return token
    }

    fun issueDryRunTestToken(): BookingToken {
        val token = BookingToken(
            isAutoLoginOnly = false,
            isDryRunTest = true,
            isManualTrigger = true,
            expiresAt = System.currentTimeMillis() + 90000L
        )
        activeToken = token
        return token
    }

    fun consumeToken(): BookingToken? {
        val current = activeToken
        activeToken = null
        return if (current != null && System.currentTimeMillis() <= current.expiresAt) {
            current
        } else {
            null
        }
    }

    fun isBookingInProgress(): Boolean {
        val current = activeToken ?: return false
        return System.currentTimeMillis() <= current.expiresAt
    }

    fun cancelAll() {
        activeToken = null
    }
}
