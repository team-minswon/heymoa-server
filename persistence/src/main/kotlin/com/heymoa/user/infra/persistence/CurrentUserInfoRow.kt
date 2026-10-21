package com.heymoa.user.infra.persistence

import com.heymoa.shared.domain.Language
import com.heymoa.user.application.dto.CurrentUserInfoProjection
import com.querydsl.core.annotations.QueryProjection

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [CurrentUserInfoProjection] 으로 나간다. */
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
