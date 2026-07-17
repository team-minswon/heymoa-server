package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.LogoutService
import com.heymoa.auth.application.RefreshTokensService
import com.heymoa.auth.application.dto.LogoutCommand
import com.heymoa.auth.application.dto.RefreshTokensCommand
import com.heymoa.auth.presentation.api.dto.LogoutResponse
import com.heymoa.auth.presentation.api.dto.RefreshTokensResponse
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
        val ipAddress = getClientIp(httpRequest)
        val command = RefreshTokensCommand(
            refreshToken = refreshToken,
            ipAddress = ipAddress,
            userAgent = userAgent,
        )
        val result = refreshTokensService(command)
        val accessTokenCookie = authCookieWriter.createAccessTokenCookie(result.accessToken).toString()
        val refreshTokenCookie = authCookieWriter.createRefreshTokenCookie(result.refreshToken).toString()

        servletResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            accessTokenCookie,
        )
        servletResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            refreshTokenCookie,
        )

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

    private fun getClientIp(request: HttpServletRequest): String {
        val xff = request.getHeader("X-Forwarded-For")
        if (!xff.isNullOrBlank()) {
            return xff.split(",")[0].trim()
        }
        return request.remoteAddr
    }
}
