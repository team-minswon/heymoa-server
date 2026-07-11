package com.heymoa.common.presentation.api.response

import io.swagger.v3.oas.annotations.media.Schema

data class AppErrorBody(
    @field:Schema(description = "에러 코드", example = "BAD_REQUEST")
    val code: String,
    @field:Schema(description = "에러 메시지", example = "잘못된 요청입니다.")
    val message: String,
    @field:Schema(description = "필드별 상세 오류", nullable = true)
    val details: List<AppErrorDetail>? = null,
) {
    constructor(type: AppErrorType) : this(
        code = type.name,
        message = type.message,
    )

    constructor(type: AppErrorType, details: List<AppErrorDetail>) : this(
        code = type.name,
        message = type.message,
        details = details,
    )
}
