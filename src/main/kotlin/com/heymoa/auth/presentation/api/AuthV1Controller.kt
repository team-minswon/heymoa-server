package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.LogoutSessionService
import com.heymoa.auth.application.RefreshSessionTokensService
import com.heymoa.auth.application.dto.LogoutCommand
import com.heymoa.auth.application.dto.RefreshCommand
import com.heymoa.auth.presentation.api.dto.AuthTokenResponse
import com.heymoa.auth.presentation.api.dto.toResponse
import com.heymoa.common.presentation.api.response.AppResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/auth")
class AuthV1Controller(
    private val refreshSessionTokensService: RefreshSessionTokensService,
    private val logoutSessionService: LogoutSessionService,
    private val authCookieWriter: AuthCookieWriter,
) {

    @PostMapping("/refresh")
    fun refreshSessionTokens(
        request: HttpServletRequest,
        httpResponse: HttpServletResponse,
        @RequestHeader(HttpHeaders.USER_AGENT, required = false) userAgent: String?,
        @CookieValue(name = "\${auth.refresh-token.cookie.name}", required = false) refreshToken: String?,
    ): ResponseEntity<AppResponse<AuthTokenResponse>> {
        val ipAddress = getClientIp(request)
        val command = RefreshCommand(
            refreshToken = refreshToken,
            ipAddress = ipAddress,
            userAgent = userAgent,
        )
        val result = refreshSessionTokensService(command = command)

        httpResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createAccessTokenCookie(result.accessToken).toString(),
        )
        httpResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createRefreshTokenCookie(result.refreshToken).toString(),
        )

        val response = result.toResponse()
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @PostMapping("/logout")
    fun logoutSession(
        @CookieValue(name = "\${auth.refresh-token.cookie.name}", required = false) refreshToken: String?,
        httpResponse: HttpServletResponse,
    ): ResponseEntity<AppResponse<String>> {
        val command = LogoutCommand(refreshToken)
        logoutSessionService(command = command)

        httpResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createExpiredAccessTokenCookie().toString(),
        )
        httpResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createExpiredRefreshTokenCookie().toString(),
        )

        return ResponseEntity.ok(AppResponse.success("성공적으로 로그아웃 했습니다."))
    }

    private fun getClientIp(request: HttpServletRequest): String {
        val xff = request.getHeader("X-Forwarded-For")
        if (!xff.isNullOrBlank()) {
            return xff.split(",")[0].trim()
        }
        return request.remoteAddr
    }
}
