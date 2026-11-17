package com.heymoa.common.presentation.api

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Component
import org.springframework.web.servlet.LocaleResolver
import java.util.Locale

/**
 * 빈 이름이 `localeResolver` 라 DispatcherServlet 이 이것으로 `LocaleContextHolder` 를 채웁니다. DispatcherServlet 밖(보안 필터)은 [resolve]
 * 를 직접 부릅니다.
 */
@Component("localeResolver")
class ApiLocaleResolver : LocaleResolver {
    override fun resolveLocale(request: HttpServletRequest): Locale = of(request)

    override fun setLocale(request: HttpServletRequest, response: HttpServletResponse?, locale: Locale?) =
        throw UnsupportedOperationException("요청 언어는 Accept-Language 로만 정한다")

    companion object {
        private val SUPPORTED = listOf(Locale.KOREAN, Locale.ENGLISH)

        fun of(request: HttpServletRequest): Locale = resolve(request.getHeader(HttpHeaders.ACCEPT_LANGUAGE))

        fun resolve(acceptLanguage: String?): Locale {
            val ranges = acceptLanguage?.let { runCatching { Locale.LanguageRange.parse(it) }.getOrNull() }.orEmpty()
            return ranges.firstNotNullOfOrNull { range ->
                val language = range.range.substringBefore('-')
                SUPPORTED.firstOrNull { it.language.equals(language, ignoreCase = true) }
            } ?: Locale.KOREAN
        }
    }
}
