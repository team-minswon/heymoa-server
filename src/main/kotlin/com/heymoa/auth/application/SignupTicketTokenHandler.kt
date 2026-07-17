package com.heymoa.auth.application

import com.heymoa.common.application.IssuedOpaqueToken
import com.heymoa.common.application.OpaqueTokenCodec
import com.heymoa.common.presentation.api.security.AuthProperties
import org.springframework.stereotype.Component

@Component
class SignupTicketTokenHandler(private val authProperties: AuthProperties, private val codec: OpaqueTokenCodec) {
    fun issue(): IssuedOpaqueToken = codec.issue(authProperties.signupTicket.hashSecret)

    fun digest(rawToken: String): String = codec.digest(rawToken, authProperties.signupTicket.hashSecret)
}
