package com.heymoa.auth.application.dto

data class ConfirmSignupResult(
    val userId: String,
    val defaultWorkspaceId: String,
    val invitationId: String?,
    val accessToken: String,
    val refreshToken: String,
)
