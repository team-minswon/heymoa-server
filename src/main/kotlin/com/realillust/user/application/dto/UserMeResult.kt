package com.realillust.user.application.dto

data class UserMeResult(
    val id: Long,
    val email: String?,
    val name: String?,
    val image: String?,
    val onboardingCompleted: Boolean,
)
