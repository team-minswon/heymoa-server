package com.realillust.auth.application.dto

import com.realillust.user.domain.User

data class AuthenticatedUserResult(
    val id: Long,
    val email: String?,
    val name: String?,
    val profileImageUrl: String?,
) {
    companion object {
        fun from(user: User): AuthenticatedUserResult {
            return AuthenticatedUserResult(
                id = user.id,
                email = user.email,
                name = user.name,
                profileImageUrl = user.profileImageUrl,
            )
        }
    }
}
