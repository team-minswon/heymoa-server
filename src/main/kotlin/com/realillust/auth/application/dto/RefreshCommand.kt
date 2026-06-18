package com.realillust.auth.application.dto

data class RefreshCommand(
    val refreshToken: String?,
    val userAgent: String?,
)
