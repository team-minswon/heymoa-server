package com.heymoa.auth.application.dto

import com.heymoa.user.application.dto.CurrentUserInfoProjection

sealed interface AuthSessionResult {
    data class Authenticated(val user: CurrentUserInfoProjection) : AuthSessionResult
    data object Anonymous : AuthSessionResult
    data object RefreshRequired : AuthSessionResult
}
