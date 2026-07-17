package com.heymoa.auth.application.dto

import java.time.Instant

data class SignupContextResult(
    val email: String,
    val name: String,
    val image: String?,
    val expiresAt: Instant,
    val invitationId: String?,
)
