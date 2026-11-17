package com.heymoa.user.infra.persistence

import com.heymoa.shared.domain.Language
import com.heymoa.user.application.dto.CurrentUserInfoProjection
import com.querydsl.core.annotations.QueryProjection

data class CurrentUserInfoRow @QueryProjection constructor(
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
    val language: String?,
) {
    fun toProjection(): CurrentUserInfoProjection = CurrentUserInfoProjection(
        userId = userId,
        name = name,
        email = email,
        image = image,
        language = language?.let(Language::of),
    )
}
