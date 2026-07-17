package com.heymoa.auth.presentation.api.dto

import com.heymoa.auth.application.dto.SignupContextResult
import java.time.Instant

data class SignupContextResponse(
    val email: String,
    val name: String,
    val image: String?,
    val expiresAt: Instant,
    val invitationId: String?,
) {
    companion object {
        fun from(result: SignupContextResult): SignupContextResponse = SignupContextResponse(
            email = result.email,
            name = result.name,
            image = result.image,
            expiresAt = result.expiresAt,
            invitationId = result.invitationId,
        )
    }
}
