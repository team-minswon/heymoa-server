package com.realillust.onboarding.presentation.api

import com.realillust.common.presentation.api.security.UserPrincipal
import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.application.exception.OnboardingRequiredException
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpMethod
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.servlet.HandlerInterceptor

@Component
class OnboardingRequiredInterceptor(private val onboardingProfileRepository: OnboardingProfileRepository) :
    HandlerInterceptor {

    override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
        if (!request.requestURI.startsWith("/v1/")) {
            return true
        }

        if (isAllowedBeforeOnboarding(request)) {
            return true
        }

        val principal = SecurityContextHolder.getContext().authentication?.principal
        if (principal !is UserPrincipal) {
            return true
        }

        if (!onboardingProfileRepository.existsCompletedByUserId(principal.userId)) {
            throw OnboardingRequiredException(
                "온보딩 미완료 사용자가 보호된 API에 접근했습니다. userId=${principal.userId} method=${request.method} uri=${request.requestURI}",
            )
        }

        return true
    }

    private fun isAllowedBeforeOnboarding(request: HttpServletRequest): Boolean {
        val uri = request.requestURI
        val method = request.method

        return uri.startsWith("/v1/auth/") ||
            (method == HttpMethod.GET.name() && uri == "/v1/users/me") ||
            (method == HttpMethod.POST.name() && uri == "/v1/onboarding/profile")
    }
}
