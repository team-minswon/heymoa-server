package com.heymoa.common.presentation.api.response

import org.springframework.context.i18n.LocaleContextHolder
import java.util.Locale

/**
 * [message] 는 요청 언어의 문구다. 기본값은 DispatcherServlet 이 `ApiLocaleResolver` 로 채운 `LocaleContextHolder` 이고,
 * DispatcherServlet 밖(보안 필터)은 `AppResponseWriter` 가 요청에서 정한 로케일을 넘긴다.
 */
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
