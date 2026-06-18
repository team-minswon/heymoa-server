package com.realillust.auth.application.dto

data class GoogleLoginCommand(
    val idToken: String,
    val userAgent: String?,
)
