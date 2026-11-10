package com.heymoa.auth.presentation.api.dto

import java.time.Instant

data class RealtimeTicketResponse(val ticket: String, val expiresAt: Instant)
