package com.heymoa.auth.application

import com.heymoa.common.application.OpaqueTokenCodec
import com.heymoa.common.presentation.api.security.AuthProperties
import org.springframework.stereotype.Component

@Component
class RefreshTokenGenerator(
    private val authProperties: AuthProperties,
    private val opaqueTokenCodec: OpaqueTokenCodec,
) {
    fun generate(): String = opaqueTokenCodec.issue(authProperties.refreshToken.hashSecret).rawValue

    fun hash(rawToken: String): String = opaqueTokenCodec.digest(rawToken, authProperties.refreshToken.hashSecret)
}
