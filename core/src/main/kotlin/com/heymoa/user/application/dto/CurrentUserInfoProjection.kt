package com.heymoa.user.application.dto

import com.querydsl.core.annotations.QueryProjection

data class CurrentUserInfoProjection @QueryProjection constructor(
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
)
