package com.heymoa.common.presentation.api

import jakarta.servlet.http.HttpServletRequest

/**
 * 요청의 클라이언트 IP를 뽑습니다.
 *
 * ALB 뒤에 있으므로 `remoteAddr`는 로드밸런서의 주소입니다. `X-Forwarded-For`의 **첫** 항목이
 * 원래 클라이언트이고, 뒤로는 거쳐온 프록시가 붙습니다.
 *
 * AuthController와 OAuth2AuthenticationSuccessHandler가 같은 코드를 각자 갖고 있었습니다.
 * MDC 필터까지 셋이 되므로 여기로 모읍니다.
 */
fun clientIpOf(request: HttpServletRequest): String {
    val forwarded = request.getHeader("X-Forwarded-For")
    if (!forwarded.isNullOrBlank()) {
        return forwarded.split(",")[0].trim()
    }

    return request.remoteAddr
}
