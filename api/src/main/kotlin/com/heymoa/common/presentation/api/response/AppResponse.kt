package com.heymoa.common.presentation.api.response

import org.springframework.context.i18n.LocaleContextHolder
import java.util.Locale

data class AppResponse<T>(val success: Boolean, val data: T? = null, val error: AppErrorBody? = null) {
    companion object {
        fun <T> success(data: T): AppResponse<T> = AppResponse(
            success = true,
            data = data,
            error = null,
        )

        fun error(error: AppErrorType, locale: Locale = LocaleContextHolder.getLocale()): AppResponse<Unit> =
            AppResponse(
                success = false,
                data = null,
                error = AppErrorBody(error, locale = locale),
            )

        fun error(error: AppErrorType, details: List<AppErrorDetail>): AppResponse<Unit> = AppResponse(
            success = false,
            data = null,
            error = AppErrorBody(error, details),
        )
    }
}
