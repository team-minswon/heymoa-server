package com.heymoa.common.presentation.api.logging

import com.heymoa.common.presentation.api.security.UserAuthenticationToken
import com.heymoa.shared.application.LogContext
import jakarta.servlet.FilterChain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.slf4j.MDC
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.servlet.HandlerMapping

class LogContextInterceptorTest {
    private val interceptor = LogContextInterceptor()
    private val keys = listOf(LogContext.USER_ID, LogContext.NOTE_ID, LogContext.WORKSPACE_ID)

    @AfterEach
    fun tearDown() {
        SecurityContextHolder.clearContext()
        MDC.clear()
    }

    private fun request(vararg variables: Pair<String, String>) = MockHttpServletRequest().apply {
        setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, mapOf(*variables))
    }

    private fun mdc() = keys.associateWith { MDC.get(it) }

    @Test
    fun `인증 사용자와 경로의 노트·워크스페이스를 싣고 끝나면 지운다`() {
        SecurityContextHolder.getContext().authentication = UserAuthenticationToken.authenticated("0USER00000001")
        val request = request("workspaceId" to "0WS0000000001", "noteId" to "0NOTE00000001")

        interceptor.preHandle(request, MockHttpServletResponse(), Any())
        assertEquals(
            mapOf(
                LogContext.USER_ID to "0USER00000001",
                LogContext.NOTE_ID to "0NOTE00000001",
                LogContext.WORKSPACE_ID to "0WS0000000001",
            ),
            mdc(),
        )

        interceptor.afterCompletion(request, MockHttpServletResponse(), Any(), null)
        keys.forEach { assertNull(MDC.get(it), it) }
    }

    @Test
    fun `경로 변수 userId 는 대상 사용자라 행위자로 싣지 않는다`() {
        interceptor.preHandle(request("userId" to "0TARGET000001"), MockHttpServletResponse(), Any())

        assertNull(MDC.get(LogContext.USER_ID))
    }

    // 비동기를 시작한 디스패치에는 afterCompletion 이 안 불린다. 필터가 안 지우면 같은 스레드의 다음 요청에 남의 노트가 붙는다
    @Test
    fun `afterCompletion 이 안 불려도 요청 필터가 끝에 지워 다음 요청으로 새지 않는다`() {
        SecurityContextHolder.getContext().authentication = UserAuthenticationToken.authenticated("0USER00000001")
        val chain = FilterChain { req, res ->
            interceptor.preHandle(req as MockHttpServletRequest, res as MockHttpServletResponse, Any())
        }

        MdcRequestFilter().doFilter(request("noteId" to "0NOTE00000001"), MockHttpServletResponse(), chain)

        keys.forEach { assertNull(MDC.get(it), it) }
    }
}
