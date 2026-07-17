package com.heymoa.invitation.application

import com.heymoa.common.application.IssuedOpaqueToken
import com.heymoa.common.application.OpaqueTokenCodec
import com.heymoa.invitation.infra.InvitationProperties
import org.springframework.stereotype.Component

@Component
class InvitationTokenHandler(private val properties: InvitationProperties, private val codec: OpaqueTokenCodec) {
    fun issue(): IssuedOpaqueToken = codec.issue(properties.tokenHashSecret)

    fun digest(rawToken: String): String = codec.digest(rawToken, properties.tokenHashSecret)
}
