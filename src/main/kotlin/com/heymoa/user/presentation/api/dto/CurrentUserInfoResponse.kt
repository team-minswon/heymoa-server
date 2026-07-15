package com.heymoa.user.presentation.api.dto

import com.heymoa.user.application.dto.CurrentUserInfoProjection

data class CurrentUserInfoResponse(val userId: String, val name: String, val email: String, val image: String?) {
    companion object {
        fun from(projection: CurrentUserInfoProjection): CurrentUserInfoResponse = CurrentUserInfoResponse(
            userId = projection.userId,
            name = projection.name,
            email = projection.email,
            image = projection.image,
        )
    }
}
