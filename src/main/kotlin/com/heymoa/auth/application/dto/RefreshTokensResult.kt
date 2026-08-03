package com.heymoa.auth.application.dto

/**
 * `refreshToken`이 null이면 회전 유예 안의 재발급입니다 — access token만 새로 나가고
 * 리프레시 쿠키는 건드리지 않습니다. 경쟁에서 이긴 요청이 이미 심어 둔 것을 덮으면 안 됩니다.
 */
data class RefreshTokensResult(val accessToken: String, val refreshToken: String?)
