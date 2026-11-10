package com.heymoa.auth.presentation.api.security

import com.heymoa.auth.application.RealtimeTicketPort
import com.heymoa.auth.application.RealtimeTicketPort.Verification
import com.heymoa.common.presentation.api.security.UserAuthenticationToken
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.web.filter.OncePerRequestFilter

/**
 * `/ws/transcriptions?ticket=` 핸드셰이크를 연결 티켓으로 인증한다(APP-1546). 티켓이 없으면 아무것도 하지 않아 쿠키 인증이 그대로 돈다.
 *
 * 거절하면 인증을 세우지 않고 넘긴다. 티켓이 있으면 쿠키 리졸버가 쿠키를 읽지 않으므로, 체인의 `authenticated` 가
 * 다른 401 과 같은 형식으로 막는다. **스프링 빈이 아니다** — 이유는 `InternalTokenAuthenticationFilter` 와 같다.
 */
class RealtimeTicketAuthenticationFilter(private val realtimeTicketPort: RealtimeTicketPort) : OncePerRequestFilter() {
    private val securityContextRepository = RequestAttributeSecurityContextRepository()

    override fun shouldNotFilter(request: HttpServletRequest): Boolean = ticketOf(request) == null

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        // 거절의 로그·지표는 검사기가 남긴다
        val result = realtimeTicketPort.verify(requireNotNull(ticketOf(request)))
        if (result is Verification.Valid) {
            val context = SecurityContextHolder.createEmptyContext()
            context.authentication = UserAuthenticationToken.authenticated(result.userId)
            SecurityContextHolder.setContext(context)
            securityContextRepository.saveContext(context, request, response)
        }
        filterChain.doFilter(request, response)
    }

    companion object {
        private const val PATH = "/ws/transcriptions"
        private const val PARAM = "ticket"

        /** 티켓이 붙은 소켓 핸드셰이크면 그 값. 쿠키 리졸버도 이것으로 쿠키를 건너뛴다. */
        fun ticketOf(request: HttpServletRequest): String? =
            if (request.requestURI == PATH) request.getParameter(PARAM) else null
    }
}
