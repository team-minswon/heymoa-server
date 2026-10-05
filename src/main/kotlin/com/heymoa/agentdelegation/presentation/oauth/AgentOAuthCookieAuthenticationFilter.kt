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
 * 인가 서버 체인에서 로그인 쿠키(`access_token`)로 사람을 확인한다. 서버 세션을 쓰지 않는다 — ECS 태스크가 여럿이어도 한
 * 인가 흐름이 어느 태스크에 닿든 이어진다.
 *
 * **SAS 인가 엔드포인트 필터보다 앞에 둔다.** 그 필터는 `BearerTokenAuthenticationFilter` 보다 먼저 돌아서, 쿠키 체인과 같은
 * resource server 방식으로는 로그인한 사람도 「로그인 안 됨」이 된다(2026-10-05 실측). 쿠키 체인과 같은 `JwtDecoder` 를
 * 써서 두 체인의 판정이 갈리지 않게 한다.
 *
 * 주체는 표준 [UsernamePasswordAuthenticationToken] 이다. SAS 가 인가 기록에 주체를 직렬화하는데, 쿠키 체인의
 * `UserAuthenticationToken` 은 Jackson 3 허용 목록 밖이라 다시 읽을 때 실패한다.
 *
 * **스프링 빈이 아니다** — 빈으로 두면 Boot 가 모든 요청의 서블릿 필터로도 등록한다. [AgentOAuthSecurityConfig] 가 만든다.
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

    /** 깨졌거나 만료된 쿠키는 「로그인 안 됨」이다 — web 입구로 가서 web 이 refresh 로 쿠키를 다시 받는다. */
    private fun subjectOf(token: String): String? = try {
        jwtDecoder.decode(token).subject?.takeIf { it.isNotBlank() }
    } catch (_: JwtException) {
        null
    }
}
