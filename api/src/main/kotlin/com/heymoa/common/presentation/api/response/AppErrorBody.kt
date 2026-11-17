package com.heymoa.common.presentation.api.response

import org.springframework.context.i18n.LocaleContextHolder
import java.util.Locale

data class AppErrorBody(val code: String, val message: String, val details: List<AppErrorDetail>? = null) {
    constructor(
        type: AppErrorType,
        details: List<AppErrorDetail>? = null,
        locale: Locale = LocaleContextHolder.getLocale(),
    ) : this(
        code = type.name,
        message = type.messageFor(locale),
        details = details,
    )
}
