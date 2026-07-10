package com.heymoa.auth.application.dto

data class IssuedAccessToken(val token: String, val expiresInSeconds: Long)
