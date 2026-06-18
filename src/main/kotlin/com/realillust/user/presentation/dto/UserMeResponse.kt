package com.realillust.user.presentation.dto

import com.realillust.user.application.dto.UserMeResult

data class UserMeResponse(
    val id: String,
    val email: String?,
    val name: String?,
    val image: String?,
)

fun UserMeResult.toResponse(): UserMeResponse {
    return UserMeResponse(
        id = id,
        email = email,
        name = name,
        image = image,
    )
}
