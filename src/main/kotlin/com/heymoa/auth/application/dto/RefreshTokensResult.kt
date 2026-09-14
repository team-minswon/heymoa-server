package com.heymoa.auth.application.dto

import java.time.Instant

/**
 * `refreshToken`은 요청이 보낸 원문 그대로입니다. 값은 바뀌지 않고 쿠키의 Max-Age 만
 * `refreshTokenExpiresAt` 까지로 밀립니다 (APP-624).
 */
data class RefreshTokensResult(val accessToken: String, val refreshToken: String, val refreshTokenExpiresAt: Instant)
