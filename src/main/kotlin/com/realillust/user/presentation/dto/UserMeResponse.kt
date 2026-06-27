package com.realillust.user.presentation.dto

data class UserMeResponse(
    val id: Long,
    val email: String?,
    val name: String?,
    val image: String?,
    val onboardingCompleted: Boolean,
)
