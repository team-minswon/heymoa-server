package com.heymoa.common.presentation.api.security

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.web.filter.OncePerRequestFilter
import java.security.MessageDigest
import kotlin.text.Charsets.UTF_8

/**
 * `/internal` 하위 전 경로의 호출자 검증 — heymoa-ai가 실어 보내는 X-Internal-Token 공유 시크릿을 대조한다.
 * 네트워크 차단(ingress)은 추가 방어선이고, 애플리케이션 레벨에서 호출자를 강제한다.
 *
 * 컨트롤러 메서드마다 검증을 호출하던 방식을 대체한다 — 그 방식은 **빠뜨리면 조용히 열려서**
 * 분석 콜백이 실제로 무방비였다. 필터는 기본값이 차단이라 새 internal 경로가 자동으로 보호된다.
 *
 * 토큰이 없거나 틀리면 인증하지 않고 그대로 통과시킨다 — 체인의 `authenticated` 규칙이 막고
 * [RestAuthenticationEntryPoint]가 다른 401과 같은 형식으로 응답한다.
 *
 * **스프링 빈이 아니다.** Boot는 빈으로 등록된 Filter를 서블릿 필터로도 자동 등록하므로, 빈이면
 * 이 필터가 모든 요청에서 한 번 더 돌아 쿠키 인증으로 세운 주체를 덮어쓸 수 있다. [SecurityConfig]가
 * internal 체인에서만 직접 만들어 끼운다.
 */
class InternalTokenAuthenticationFilter(private val token: String) : OncePerRequestFilter() {
    /**
     * 이 필터는 ASYNC 재dispatch에서 돌지 않지만(OncePerRequestFilter 기본) 인가는 그때도 돈다.
     * 홀더에만 넣으면 SSE·DeferredResult 같은 비동기 internal 엔드포인트가 재dispatch에서 인가
     * 거부된다 — Spring의 BearerTokenAuthenticationFilter와 같이 저장소에도 남긴다.
     */
    private val securityContextRepository = RequestAttributeSecurityContextRepository()

    init {
        // 빈 토큰이면 빈 헤더가 통과해 경로 전체가 열린다 — 조용히 열리느니 뜨지 않는 게 낫다.
        require(token.isNotBlank()) { "internal-api.token이 비어 있습니다." }
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val provided = request.getHeader(INTERNAL_TOKEN_HEADER)
        if (provided != null && MessageDigest.isEqual(token.toByteArray(UTF_8), provided.toByteArray(UTF_8))) {
            // 식별자 하나뿐이라 전용 Authentication 타입을 만들지 않는다.
            val context = SecurityContextHolder.createEmptyContext()
            context.authentication = UsernamePasswordAuthenticationToken(INTERNAL_PRINCIPAL, null, emptyList())
            SecurityContextHolder.setContext(context)
            securityContextRepository.saveContext(context, request, response)
        }
        filterChain.doFilter(request, response)
    }

    companion object {
        const val INTERNAL_TOKEN_HEADER = "X-Internal-Token"
        private const val INTERNAL_PRINCIPAL = "heymoa-ai"
    }
}
