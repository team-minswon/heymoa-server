package com.realillust.auth.presentation.api.dto

import com.realillust.auth.application.dto.AuthenticatedUserResult

data class AuthUserResponse(val id: Long, val email: String?, val name: String?, val image: String?)

fun AuthenticatedUserResult.toResponse(): AuthUserResponse = AuthUserResponse(
    id = id,
    email = email,
    name = name,
    image = image,
)
