package com.realillust.auth.application.dto

data class LogoutCommand(
    val refreshToken: String?,
)
