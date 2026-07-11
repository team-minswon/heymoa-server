package com.heymoa.auth.presentation.api.response

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "토큰 갱신 결과")
data class RefreshTokensResponse(
    @field:Schema(description = "처리 결과 메시지", example = "토큰이 갱신되었습니다.")
    val message: String,
)
