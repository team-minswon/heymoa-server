package com.heymoa.user.application.dto

import com.heymoa.shared.domain.Language

/** [language] 는 고르지 않았으면 null 이다(PRO-65). */
data class CurrentUserInfoProjection(
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
    val language: Language? = null,
)
