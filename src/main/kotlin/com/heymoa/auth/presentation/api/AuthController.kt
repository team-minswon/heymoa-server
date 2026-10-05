package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.GetAuthSessionService
import com.heymoa.auth.application.LogoutService
import com.heymoa.auth.application.RefreshTokensService
import com.heymoa.auth.application.dto.LogoutCommand
import com.heymoa.auth.application.dto.RefreshTokensCommand
import com.heymoa.auth.presentation.api.dto.AuthSessionResponse
import com.heymoa.auth.presentation.api.dto.LogoutResponse
import com.heymoa.auth.presentation.api.dto.RefreshTokensResponse
import com.heymoa.common.presentation.api.clientIpOf
import com.heymoa.common.presentation.api.response.AppResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

@RestController
class AuthController(
    private val getAuthSessionService: GetAuthSessionService,
    private val refreshTokensService: RefreshTokensService,
    private val logoutService: LogoutService,
    private val authCookieWriter: AuthCookieWriter,
) {

    @GetMapping("/v1/auth/session")
    fun getAuthSession(
        @CookieValue(name = "\${auth.access-token.cookie.name}", required = false) accessToken: String?,
        @CookieValue(name = "\${auth.refresh-token.cookie.name}", required = false) refreshToken: String?,
    ): ResponseEntity<AppResponse<AuthSessionResponse>> {
        val response = AuthSessionResponse.from(getAuthSessionService(accessToken, refreshToken))
        return ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(AppResponse.success(response))
    }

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
        // 값은 그대로, Max-Age 만 남은 수명으로 민다. 이 응답이 브라우저에 닿지 않아도
        // 브라우저가 든 쿠키는 여전히 이 세션이다 (APP-624).
        servletResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createRefreshTokenCookie(
                refreshToken = result.refreshToken,
                maxAge = result.refreshTokenMaxAge,
            ).toString(),
        )

        return ResponseEntity.ok(AppResponse.success(RefreshTokensResponse(message = "토큰이 갱신되었습니다.")))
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

        return ResponseEntity.ok(AppResponse.success(LogoutResponse(message = "성공적으로 로그아웃했습니다.")))
    }
}
