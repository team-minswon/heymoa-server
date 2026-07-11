package com.heymoa.common.presentation.api.response

import io.swagger.v3.oas.annotations.media.Schema

data class AppErrorDetail(
    @field:Schema(description = "오류가 발생한 필드", example = "email")
    val field: String,
    @field:Schema(description = "필드 오류 메시지", example = "올바른 이메일 형식이어야 합니다.")
    val message: String,
)
