package com.realillust.user.presentation.dto

data class UserMeResponse(
    val id: String,
    val email: String?,
    val name: String?,
    val image: String?,
)
