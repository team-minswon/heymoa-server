package com.heymoa.auth.application.dto

data class ConfirmSignupCommand(
    val rawSignupTicket: String?,
    val name: String,
    val ipAddress: String?,
    val userAgent: String?,
)
