package com.realillust.auth.application.dto

data class GoogleUserInfo(
    val providerAccountId: String,
    val email: String?,
    val emailVerified: Boolean,
    val name: String?,
    val profileImageUrl: String?,
)
