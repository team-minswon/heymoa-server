package com.heymoa.common.presentation.api.response

import io.swagger.v3.oas.annotations.media.Schema

data class AppResponse<T>(
    @field:Schema(description = "요청 성공 여부", example = "true")
    val success: Boolean,
    @field:Schema(description = "성공 응답 데이터", nullable = true)
    val data: T? = null,
    @field:Schema(description = "실패 응답 정보", nullable = true)
    val error: AppErrorBody? = null,
) {
    companion object {
        fun <T> success(data: T): AppResponse<T> = AppResponse(
            success = true,
            data = data,
            error = null,
        )

        fun error(error: AppErrorType): AppResponse<Unit> = AppResponse(
            success = false,
            data = null,
            error = AppErrorBody(error),
        )

        fun error(error: AppErrorType, details: List<AppErrorDetail>): AppResponse<Unit> = AppResponse(
            success = false,
            data = null,
            error = AppErrorBody(error, details),
        )
    }
}
