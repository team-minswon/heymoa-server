package com.heymoa.auth.application.dto

data class RefreshTokensCommand(val refreshToken: String?, val ipAddress: String?, val userAgent: String?)
