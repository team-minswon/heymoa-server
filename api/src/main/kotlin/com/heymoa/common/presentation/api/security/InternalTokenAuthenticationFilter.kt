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
 * 스프링 빈이 아닙니다. Boot 는 빈으로 등록된 Filter 를 서블릿 필터로도 자동 등록해 모든 요청에서 한 번 더 돌기 때문에 [SecurityConfig] 가 internal 체인에만 직접 끼웁니다.
 */
class InternalTokenAuthenticationFilter(private val token: String) : OncePerRequestFilter() {
    /** ASYNC 재디스패치에서는 이 필터가 안 돌지만 인가는 돌아서, Spring 의 BearerTokenAuthenticationFilter 처럼 저장소에도 남깁니다. */
    private val securityContextRepository = RequestAttributeSecurityContextRepository()

    init {
        require(token.isNotBlank()) { "internal-api.token이 비어 있습니다." }
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val provided = request.getHeader(INTERNAL_TOKEN_HEADER)
        if (provided != null && MessageDigest.isEqual(token.toByteArray(UTF_8), provided.toByteArray(UTF_8))) {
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
