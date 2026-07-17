package com.heymoa.auth.presentation.api.dto

import com.heymoa.auth.application.dto.ConfirmSignupResult

data class ConfirmSignupResponse(val userId: String, val defaultWorkspaceId: String, val invitationId: String?) {
    companion object {
        fun from(result: ConfirmSignupResult): ConfirmSignupResponse = ConfirmSignupResponse(
            userId = result.userId,
            defaultWorkspaceId = result.defaultWorkspaceId,
            invitationId = result.invitationId,
        )
    }
}
