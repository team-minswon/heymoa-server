package com.realillust.user.application.dto

import com.querydsl.core.annotations.QueryProjection

data class UserMeResult @QueryProjection constructor(
    val id: Long,
    val email: String?,
    val name: String?,
    val image: String?,
    val onboardingCompleted: Boolean,
)
