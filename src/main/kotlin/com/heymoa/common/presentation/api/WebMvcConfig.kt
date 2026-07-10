package com.heymoa.common.presentation.api

import com.heymoa.onboarding.presentation.api.OnboardingRequiredInterceptor
import org.springframework.context.annotation.Configuration
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

@Configuration
class WebMvcConfig(private val onboardingRequiredInterceptor: OnboardingRequiredInterceptor) : WebMvcConfigurer {
    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(onboardingRequiredInterceptor)
    }
}
