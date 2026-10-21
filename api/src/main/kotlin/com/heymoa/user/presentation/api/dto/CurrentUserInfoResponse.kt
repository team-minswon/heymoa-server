package com.heymoa.user.presentation.api.dto

import com.heymoa.user.application.dto.CurrentUserInfoProjection

/** [language] 는 화면 언어 `ko`·`en`, 고르지 않았으면 null 이다(PRO-65). */
data class CurrentUserInfoResponse(
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
    val language: String?,
) {
    companion object {
        fun from(projection: CurrentUserInfoProjection): CurrentUserInfoResponse = CurrentUserInfoResponse(
            userId = projection.userId,
            name = projection.name,
            email = projection.email,
            image = projection.image,
            language = projection.language?.code,
        )
    }
}
