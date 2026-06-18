package com.realillust.auth.presentation.dto

import com.realillust.auth.application.dto.AuthenticatedUserResult

data class AuthUserResponse(
    val id: Long,
    val email: String?,
    val name: String?,
    val profileImageUrl: String?,
)

fun AuthenticatedUserResult.toResponse(): AuthUserResponse {
    return AuthUserResponse(
        id = id,
        email = email,
        name = name,
        profileImageUrl = profileImageUrl,
    )
}
