package com.heymoa.auth.application

import org.springframework.stereotype.Component

@Component
class InvitationReturnToParser {
    fun parseInvitationId(returnTo: String): String? = INVITATION_PATH.matchEntire(returnTo)?.groupValues?.get(1)

    private companion object {
        val INVITATION_PATH = Regex("^/invitations/([0-9A-HJKMNP-TV-Z]{13})$")
    }
}
