package com.heymoa.auth.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonValue
import com.heymoa.auth.application.dto.AuthSessionResult
import com.heymoa.user.presentation.api.dto.CurrentUserInfoResponse

enum class AuthSessionState(@get:JsonValue val value: String) {
    AUTHENTICATED("authenticated"),
    ANONYMOUS("anonymous"),
    REFRESH_REQUIRED("refresh_required"),
}

data class AuthSessionResponse(
    val state: AuthSessionState,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val user: CurrentUserInfoResponse? = null,
) {
    companion object {
        fun from(result: AuthSessionResult): AuthSessionResponse = when (result) {
            is AuthSessionResult.Authenticated -> AuthSessionResponse(
                AuthSessionState.AUTHENTICATED,
                CurrentUserInfoResponse.from(result.user),
            )

            AuthSessionResult.Anonymous -> AuthSessionResponse(AuthSessionState.ANONYMOUS)

            AuthSessionResult.RefreshRequired -> AuthSessionResponse(AuthSessionState.REFRESH_REQUIRED)
        }
    }
}
