package com.heymoa.common.presentation.api.security

import java.time.Instant

/** [tokenExpiresAt] 은 이 요청을 인증한 액세스 토큰의 만료 시각입니다. 오래 열린 스트림이 그 시각을 넘겨 살지 않게 씁니다. 토큰이 아닌 인증이면 null 입니다. */
data class UserPrincipal(val userId: String, val tokenExpiresAt: Instant? = null)
