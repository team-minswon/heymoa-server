package com.realillust.common.presentation.api.response

data class AppResponse<T>(val success: Boolean, val data: T? = null, val error: AppErrorBody? = null) {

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
