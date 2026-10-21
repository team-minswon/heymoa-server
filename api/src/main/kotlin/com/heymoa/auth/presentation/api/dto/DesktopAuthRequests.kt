package com.heymoa.auth.presentation.api.dto

import com.heymoa.shared.domain.Language
import jakarta.validation.constraints.Pattern

data class DesktopLoginStartRequest(
    @field:Pattern(regexp = "[A-Za-z0-9_-]{32,128}") val state: String,
    @field:Pattern(regexp = "[A-Za-z0-9_-]{43}") val codeChallenge: String,
    /** 인증 완료 화면 언어(PRO-65). 구버전 앱은 보내지 않고, 그러면 한국어다 */
    @field:Pattern(regexp = Language.PATTERN) val language: String? = null,
) {
    fun toLanguage(): Language? = language?.let(Language::of)
}
data class DesktopLoginExchangeRequest(
    @field:Pattern(regexp = "[A-Za-z0-9_-]{43}") val code: String,
    @field:Pattern(regexp = "[A-Za-z0-9_-]{32,128}") val state: String,
    @field:Pattern(regexp = "[A-Za-z0-9._~-]{43,128}") val codeVerifier: String,
)
data class DesktopAuthorizeResponse(val authorizeUrl: String)
