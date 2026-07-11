package com.heymoa.user.presentation.api.dto

import com.heymoa.user.application.dto.CurrentUserInfoProjection
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "현재 사용자 정보")
data class CurrentUserInfoResponse(
    @field:Schema(description = "사용자 ID", example = "0HZX2K7M9Q4AB")
    val userId: String,
    @field:Schema(description = "사용자 이름", example = "홍길동")
    val name: String,
    @field:Schema(description = "이메일", example = "user@example.com")
    val email: String,
) {
    companion object {
        fun from(projection: CurrentUserInfoProjection): CurrentUserInfoResponse = CurrentUserInfoResponse(
            userId = projection.userId,
            name = projection.name,
            email = projection.email,
        )
    }
}
