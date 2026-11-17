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

/** 스프링 빈이 아닙니다. 이유는 `InternalTokenAuthenticationFilter` 와 같습니다. */
class RealtimeTicketAuthenticationFilter(private val realtimeTicketPort: RealtimeTicketPort) : OncePerRequestFilter() {
    private val securityContextRepository = RequestAttributeSecurityContextRepository()

    override fun shouldNotFilter(request: HttpServletRequest): Boolean = ticketOf(request) == null

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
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

        fun ticketOf(request: HttpServletRequest): String? =
            if (request.requestURI == PATH) request.getParameter(PARAM) else null
    }
}
