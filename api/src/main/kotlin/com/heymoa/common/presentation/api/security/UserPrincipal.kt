package com.heymoa.common.presentation.api.security

import java.time.Instant

/**
 * 인증된 사용자. [tokenExpiresAt] 은 이 요청을 인증한 액세스 토큰의 만료 시각이다 — 인증은 요청 시점에 한 번만 보므로 오래
 * 열려 있는 스트림(`GET /v1/events`)이 그 시각을 넘겨 살지 않게 쓴다(APP-1331). 토큰이 아닌 인증이면 null 이다.
 */
data class UserPrincipal(val userId: String, val tokenExpiresAt: Instant? = null)
