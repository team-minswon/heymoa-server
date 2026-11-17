package com.heymoa.auth.application.dto

import java.time.Duration

data class RefreshTokensResult(val accessToken: String, val refreshToken: String, val refreshTokenMaxAge: Duration)
