package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.LogoutService
import com.heymoa.auth.application.RefreshTokensService
import com.heymoa.auth.application.dto.LogoutCommand
import com.heymoa.auth.application.dto.RefreshTokensCommand
import com.heymoa.auth.presentation.api.dto.LogoutResponse
import com.heymoa.auth.presentation.api.dto.RefreshTokensResponse
import com.heymoa.common.presentation.api.clientIpOf
import com.heymoa.common.presentation.api.response.AppResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

@RestController
class AuthController(
    private val refreshTokensService: RefreshTokensService,
    private val logoutService: LogoutService,
    private val authCookieWriter: AuthCookieWriter,
) {

    @PostMapping("/v1/auth/refresh")
    fun refreshTokens(
        httpRequest: HttpServletRequest,
        servletResponse: HttpServletResponse,
        @RequestHeader(HttpHeaders.USER_AGENT, required = false) userAgent: String?,
        @CookieValue(name = "\${auth.refresh-token.cookie.name}", required = false)
        refreshToken: String?,
    ): ResponseEntity<AppResponse<RefreshTokensResponse>> {
        val ipAddress = clientIpOf(httpRequest)
        val command = RefreshTokensCommand(
            refreshToken = refreshToken,
            ipAddress = ipAddress,
            userAgent = userAgent,
        )
        val result = refreshTokensService(command)

        servletResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createAccessTokenCookie(result.accessToken).toString(),
        )
        // 회전 유예 안의 재발급이면 null입니다. 이미 심긴 리프레시 쿠키를 덮지 않습니다.
        result.refreshToken?.let { refreshToken ->
            servletResponse.addHeader(
                HttpHeaders.SET_COOKIE,
                authCookieWriter.createRefreshTokenCookie(refreshToken).toString(),
            )
        }

        val response = RefreshTokensResponse(message = "토큰이 갱신되었습니다.")
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }

    @PostMapping("/v1/auth/logout")
    fun logout(
        @CookieValue(name = "\${auth.refresh-token.cookie.name}", required = false)
        refreshToken: String?,
        servletResponse: HttpServletResponse,
    ): ResponseEntity<AppResponse<LogoutResponse>> {
        val command = LogoutCommand(refreshToken = refreshToken)
        logoutService(command)
        val accessTokenCookie = authCookieWriter.createExpiredAccessTokenCookie().toString()
        val refreshTokenCookie = authCookieWriter.createExpiredRefreshTokenCookie().toString()

        servletResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            accessTokenCookie,
        )
        servletResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            refreshTokenCookie,
        )

        val response = LogoutResponse(message = "성공적으로 로그아웃했습니다.")
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }
}
