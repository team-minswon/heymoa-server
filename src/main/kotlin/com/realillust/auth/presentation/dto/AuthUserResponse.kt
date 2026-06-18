package com.realillust.auth.presentation.dto

import com.realillust.auth.application.dto.AuthenticatedUserResult

data class AuthUserResponse(
    val id: String,
    val email: String?,
    val name: String?,
    val image: String?,
)

fun AuthenticatedUserResult.toResponse(): AuthUserResponse {
    return AuthUserResponse(
        id = id,
        email = email,
        name = name,
        image = image,
    )
}
