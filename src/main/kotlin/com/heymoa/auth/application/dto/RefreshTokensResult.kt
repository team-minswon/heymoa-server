package com.heymoa.auth.application.dto

import java.time.Duration

/**
 * `refreshToken`은 요청이 보낸 원문 그대로입니다. 값은 바뀌지 않고 쿠키의 Max-Age 만
 * [refreshTokenMaxAge] 만큼 다시 밀립니다 (APP-624).
 *
 * **만료 시각이 아니라 남은 수명을 준다.** 시각을 주면 받는 쪽이 「지금」을 다시 읽어 빼야 하는데,
 * 그 자리가 컨트롤러라 presentation 이 시계를 들게 된다 — 슬라이스 검사에서 `Clock` 빈이 없어
 * 컨텍스트가 죽기도 한다. 뺄 것을 아는 쪽은 세션을 민 서비스다.
 */
data class RefreshTokensResult(val accessToken: String, val refreshToken: String, val refreshTokenMaxAge: Duration)
