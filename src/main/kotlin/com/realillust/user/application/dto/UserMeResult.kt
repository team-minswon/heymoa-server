package com.realillust.user.application.dto

import com.realillust.user.domain.User

data class UserMeResult(
    val id: Long,
    val email: String?,
    val name: String?,
    val image: String?,
    val onboardingCompleted: Boolean,
) {
    companion object {
        fun from(user: User): UserMeResult = UserMeResult(
            id = user.id,
            email = user.email,
            name = user.name,
            image = user.image,
            onboardingCompleted = false,
        )
    }
}
