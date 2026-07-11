package com.heymoa.auth.presentation.api.response

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "로그아웃 결과")
data class LogoutResponse(
    @field:Schema(description = "처리 결과 메시지", example = "성공적으로 로그아웃했습니다.")
    val message: String,
)
