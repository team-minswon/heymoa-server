package com.heymoa.auth.presentation.api

import com.heymoa.auth.presentation.api.exception.InvalidSignupOriginException
import com.heymoa.common.presentation.api.security.AuthProperties
import org.springframework.stereotype.Component

@Component
class SignupOriginValidator(private val authProperties: AuthProperties) {
    fun validate(origin: String?) {
        if (origin == null || origin !in authProperties.cors.allowedOrigins) {
            throw InvalidSignupOriginException()
        }
    }
}
