package com.heymoa.auth.application

import java.time.Instant

interface RealtimeTicketPort {
    fun issue(userId: String): RealtimeTicket

    fun verify(ticket: String): Verification

    data class RealtimeTicket(val value: String, val expiresAt: Instant)

    sealed interface Verification {
        data class Valid(val userId: String) : Verification

        data class Rejected(val reason: String) : Verification
    }
}
