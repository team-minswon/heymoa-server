package com.realillust.user.application.dto

import com.realillust.user.domain.User

data class UserMeResult(
    val id: String,
    val email: String?,
    val name: String?,
    val image: String?,
) {
    companion object {
        fun from(user: User): UserMeResult {
            return UserMeResult(
                id = user.id,
                email = user.email,
                name = user.name,
                image = user.image,
            )
        }
    }
}
