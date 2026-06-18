package com.realillust.auth.application.dto

import com.realillust.user.domain.User

data class AuthenticatedUserResult(
    val id: String,
    val email: String?,
    val name: String?,
    val image: String?,
) {
    companion object {
        fun from(user: User): AuthenticatedUserResult {
            return AuthenticatedUserResult(
                id = user.id,
                email = user.email,
                name = user.name,
                image = user.image,
            )
        }
    }
}
