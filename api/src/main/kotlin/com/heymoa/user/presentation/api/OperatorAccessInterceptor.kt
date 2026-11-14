package com.heymoa.user.presentation.api

import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.user.application.OperatorAccessHandler
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpMethod
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.resource.NoResourceFoundException

/**
 * 운영자 전용 경로를 한 곳에서 지킨다(APP-1615). [OPERATOR_PATHS] 아래는 로그인 사용자가 운영자([OperatorAccessHandler])여야 하고, 아니면
 * 이 서버에 없는 경로와 **같은 404**([NoResourceFoundException] → 전역 예외 핸들러)다 — 입구를 드러내지 않는다.
 *
 * 인터셉터라 핸들러 인자(본문 변환·`@Valid`·경로 변수 변환)보다 먼저 돈다. 그래서 운영자가 아니면 본문이 깨졌어도 400 이 아니라 404 다.
 * 로그인하지 않은 요청은 여기 닿기 전에 보안 체인이 401 로 끝낸다.
 */
@Component
class OperatorAccessInterceptor(private val operators: OperatorAccessHandler) :
    HandlerInterceptor,
    WebMvcConfigurer {

    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(this).addPathPatterns(*OPERATOR_PATHS)
    }

    override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
        val userId = (SecurityContextHolder.getContext().authentication?.principal as? UserPrincipal)?.userId
        if (userId == null || !operators.isOperator(userId)) {
            val uri = request.requestURI
            throw NoResourceFoundException(HttpMethod.valueOf(request.method), uri, uri.removePrefix("/"))
        }
        return true
    }

    companion object {
        /** 운영자 전용 경로의 유일한 목록이다. */
        val OPERATOR_PATHS = arrayOf("/v1/admin/**", "/v1/billing/operator/**")
    }
}
