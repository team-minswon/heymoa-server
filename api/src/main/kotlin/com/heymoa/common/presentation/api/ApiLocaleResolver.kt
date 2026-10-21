package com.heymoa.common.presentation.api

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Component
import org.springframework.web.servlet.LocaleResolver
import java.util.Locale

/**
 * 오류 문구의 언어를 `Accept-Language` 에서 정한다(PRO-65). ko·en 중 가중치 순으로 먼저 맞는 것이고, 지역 꼬리(`en-US`)는
 * 언어로만 본다. 헤더가 없거나 깨졌거나 맞는 것이 없으면 ko 다. 계정 설정은 읽지 않는다 — 오류 경로에 DB 조회를 더하지 않는다.
 *
 * 빈 이름이 `localeResolver` 라 DispatcherServlet 이 이것으로 `LocaleContextHolder` 를 채운다. 그래서 `AppErrorType` 문구와
 * 검증 메시지(`ValidationMessages`)가 같은 언어로 나온다. 늘 [Locale.KOREAN]·[Locale.ENGLISH] 둘 중 하나를 돌려주므로
 * 검증 번들이 JVM 기본 로케일로 새지 않는다. DispatcherServlet 밖(보안 필터)은 [resolve] 를 직접 부른다.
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
