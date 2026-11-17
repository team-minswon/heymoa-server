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

/** 운영자가 아니면 없는 경로와 같은 404 입니다. 인터셉터라 본문 변환·`@Valid` 보다 먼저 돌아 본문이 깨졌어도 400 이 아니라 404 입니다. */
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
        val OPERATOR_PATHS = arrayOf("/v1/admin/**", "/v1/billing/operator/**")
    }
}
