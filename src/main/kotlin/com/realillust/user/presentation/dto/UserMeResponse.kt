package com.realillust.user.presentation.dto

import com.realillust.user.application.dto.UserMeResult

data class UserMeResponse(
    val id: Long,
    val email: String?,
    val name: String?,
    val profileImageUrl: String?,
)

fun UserMeResult.toResponse(): UserMeResponse {
    return UserMeResponse(
        id = id,
        email = email,
        name = name,
        profileImageUrl = profileImageUrl,
    )
}
