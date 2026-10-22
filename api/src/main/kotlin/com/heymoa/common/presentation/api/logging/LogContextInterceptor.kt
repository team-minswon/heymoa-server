package com.heymoa.common.presentation.api.logging

import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.shared.application.LogContext
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.HandlerMapping
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/**
 * 요청의 행위자 `userId` 와 경로 변수 `noteId`·`workspaceId` 를 MDC 에 싣는다. 그래야 메시지에 그 키를 안 적은 줄(외부 호출·
 * 예외 응답·SQL 실패)까지 Loki 에서 `| noteId="…"`·`| userId="…"` 로 한 노트·한 사용자의 흐름에 묶인다(APP-1362).
 *
 * 필터가 아니라 인터셉터인 이유는 둘 다 필터 시점에는 없어서다 — 인증은 보안 필터 뒤에, 경로 변수는 핸들러 매핑 뒤에 정해진다.
 * 경로 변수 `{userId}` 는 대상 사용자라 싣지 않는다. 행위자는 인증 주체뿐이다.
 *
 * 지우는 것은 [afterCompletion] 과 [MdcRequestFilter] 둘이다. 비동기 재디스패치(SSE)에는 필터가 다시 안 돌아 인터셉터가 지우고,
 * 비동기를 시작한 첫 디스패치에는 `afterCompletion` 이 안 불려 필터가 지운다.
 */
@Component
class LogContextInterceptor :
    HandlerInterceptor,
    WebMvcConfigurer {

    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(this)
    }

    override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
        (SecurityContextHolder.getContext().authentication?.principal as? UserPrincipal)
            ?.let { MDC.put(LogContext.USER_ID, it.userId) }
        @Suppress("UNCHECKED_CAST")
        val variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) as? Map<String, String>
        // 경로 변수는 검증 전 사용자 입력이다. TSID 는 13자라 길이만 잘라 로그 오염을 막는다
        variables?.get(LogContext.NOTE_ID)?.let { MDC.put(LogContext.NOTE_ID, it.take(MAX_ID_LENGTH)) }
        variables?.get(LogContext.WORKSPACE_ID)?.let { MDC.put(LogContext.WORKSPACE_ID, it.take(MAX_ID_LENGTH)) }
        return true
    }

    override fun afterCompletion(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any,
        ex: Exception?,
    ) = clear()

    companion object {
        private const val MAX_ID_LENGTH = 32

        fun clear() {
            MDC.remove(LogContext.USER_ID)
            MDC.remove(LogContext.NOTE_ID)
            MDC.remove(LogContext.WORKSPACE_ID)
        }
    }
}
