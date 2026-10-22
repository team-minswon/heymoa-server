package com.heymoa.common.presentation.api.logging

import com.heymoa.common.presentation.api.clientIpOf
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.util.UUID

/**
 * 요청 하나를 로그에서 이어 볼 수 있게 MDC에 맥락을 심습니다.
 *
 * 스택트레이스를 걷어내면서(APP-206) 로그가 98% 줄었는데, 남은 한 줄만으로 원인을 좁히려면
 * **어느 요청이었나**를 알 수 있어야 합니다. 스택은 "코드의 어디"를 알려줬지만 대부분의
 * 4xx는 코드 위치가 아니라 요청의 출처가 궁금한 것들입니다.
 *
 * `requestId`만 로그 패턴에 넣습니다(`application.yml`의 `logging.pattern.level`).
 * IP와 User-Agent는 MDC에 두되 패턴에는 안 넣습니다 — 모든 줄에 붙이면 다시 부피가 늘고,
 * IP는 개인정보에 가깝습니다. 필요한 자리(인증 실패)에서만 꺼내 씁니다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class MdcRequestFilter : OncePerRequestFilter() {

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        // 외부에서 준 값을 그대로 믿지 않습니다. 길이를 잘라 로그 오염을 막습니다.
        val requestId = request.getHeader(REQUEST_ID_HEADER)
            ?.takeIf { it.isNotBlank() }
            ?.take(MAX_REQUEST_ID_LENGTH)
            ?: UUID.randomUUID().toString().replace("-", "").take(GENERATED_REQUEST_ID_LENGTH)

        MDC.put(REQUEST_ID, requestId)
        MDC.put(CLIENT_IP, clientIpOf(request))
        request.getHeader("User-Agent")?.take(MAX_USER_AGENT_LENGTH)?.let { MDC.put(USER_AGENT, it) }

        try {
            filterChain.doFilter(request, response)
        } finally {
            // 스레드는 재사용됩니다. 안 지우면 다음 요청의 로그에 남의 맥락이 붙습니다.
            MDC.remove(REQUEST_ID)
            MDC.remove(CLIENT_IP)
            MDC.remove(USER_AGENT)
            LogContextInterceptor.clear()
        }
    }

    companion object {
        const val REQUEST_ID = "requestId"
        const val CLIENT_IP = "clientIp"
        const val USER_AGENT = "userAgent"

        private const val REQUEST_ID_HEADER = "X-Request-Id"
        private const val MAX_REQUEST_ID_LENGTH = 64

        // 16 hex = 64비트. 8자리(32비트)는 생일 문제로 약 7만 7천 요청에서 충돌 확률이
        // 50%라 서로 다른 요청이 같은 ID로 묶인다.
        private const val GENERATED_REQUEST_ID_LENGTH = 16
        private const val MAX_USER_AGENT_LENGTH = 200
    }
}
