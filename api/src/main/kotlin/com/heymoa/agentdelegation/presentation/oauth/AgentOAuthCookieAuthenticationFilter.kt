package com.heymoa.agentdelegation.presentation.oauth

import com.heymoa.common.presentation.api.security.CookieBearerTokenResolver
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.web.filter.OncePerRequestFilter

/**
 * SAS 인가 엔드포인트 필터보다 앞에 둡니다. 그 필터는 `BearerTokenAuthenticationFilter` 보다 먼저 돌아 resource server 방식으로는
 * 로그인한 사람도 로그인 안 됨이 됩니다. 주체는 [UsernamePasswordAuthenticationToken] 입니다. SAS 가 주체를 직렬화하는데
 * `UserAuthenticationToken` 은 Jackson 3 허용 목록 밖이라 다시 읽을 때 실패합니다. 스프링 빈이 아닙니다.
 */
class AgentOAuthCookieAuthenticationFilter(
    private val jwtDecoder: JwtDecoder,
    private val tokenResolver: CookieBearerTokenResolver,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val userId = tokenResolver.resolve(request)?.let(::subjectOf)
        if (userId != null) {
            val context = SecurityContextHolder.createEmptyContext()
            context.authentication = UsernamePasswordAuthenticationToken.authenticated(userId, null, emptyList())
            SecurityContextHolder.setContext(context)
        }
        filterChain.doFilter(request, response)
    }

    private fun subjectOf(token: String): String? = try {
        jwtDecoder.decode(token).subject?.takeIf { it.isNotBlank() }
    } catch (_: JwtException) {
        null
    }
}
