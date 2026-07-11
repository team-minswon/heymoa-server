package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.LogoutService
import com.heymoa.auth.application.RefreshTokensService
import com.heymoa.auth.application.dto.LogoutCommand
import com.heymoa.auth.application.dto.RefreshTokensCommand
import com.heymoa.auth.presentation.api.response.LogoutResponse
import com.heymoa.auth.presentation.api.response.RefreshTokensResponse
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
    private val refreshTokensService: RefreshTokensService,
    private val logoutService: LogoutService,
    private val authCookieWriter: AuthCookieWriter,
) {

    @PostMapping("/refresh")
    fun refreshTokens(
        httpRequest: HttpServletRequest,
        httpResponse: HttpServletResponse,
        @RequestHeader(HttpHeaders.USER_AGENT, required = false) userAgent: String?,
        @CookieValue(name = "\${auth.refresh-token.cookie.name}", required = false) refreshToken: String?,
    ): ResponseEntity<AppResponse<RefreshTokensResponse>> {
        val ipAddress = getClientIp(httpRequest)
        val command = RefreshTokensCommand(
            refreshToken = refreshToken,
            ipAddress = ipAddress,
            userAgent = userAgent,
        )
        val result = refreshTokensService(command)

        httpResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createAccessTokenCookie(result.accessToken).toString(),
        )
        httpResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createRefreshTokenCookie(result.refreshToken).toString(),
        )

        return ResponseEntity.ok(
            AppResponse.success(RefreshTokensResponse(message = "토큰이 갱신되었습니다.")),
        )
    }

    @PostMapping("/logout")
    fun logout(
        @CookieValue(name = "\${auth.refresh-token.cookie.name}", required = false) refreshToken: String?,
        httpResponse: HttpServletResponse,
    ): ResponseEntity<AppResponse<LogoutResponse>> {
        val command = LogoutCommand(refreshToken = refreshToken)
        logoutService(command)

        httpResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createExpiredAccessTokenCookie().toString(),
        )
        httpResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createExpiredRefreshTokenCookie().toString(),
        )

        return ResponseEntity.ok(
            AppResponse.success(LogoutResponse(message = "성공적으로 로그아웃했습니다.")),
        )
    }

    private fun getClientIp(request: HttpServletRequest): String {
        val xff = request.getHeader("X-Forwarded-For")
        if (!xff.isNullOrBlank()) {
            return xff.split(",")[0].trim()
        }
        return request.remoteAddr
    }
}
