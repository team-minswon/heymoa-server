package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.LogoutService
import com.heymoa.auth.application.RefreshTokensService
import com.heymoa.auth.application.dto.LogoutCommand
import com.heymoa.auth.application.dto.RefreshTokensCommand
import com.heymoa.auth.presentation.api.response.LogoutResponse
import com.heymoa.auth.presentation.api.response.RefreshTokensResponse
import com.heymoa.common.presentation.api.response.AppResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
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
@Tag(name = "Auth", description = "인증 API")
class AuthV1Controller(
    private val refreshTokensService: RefreshTokensService,
    private val logoutService: LogoutService,
    private val authCookieWriter: AuthCookieWriter,
) {

    @PostMapping("/refresh")
    @Operation(
        summary = "토큰 갱신",
        description = "refresh_token 쿠키를 검증하고 access_token과 refresh_token 쿠키를 갱신합니다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "토큰 갱신 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "400", description = "refresh token이 없거나 유효하지 않음"),
            ApiResponse(responseCode = "500", description = "서버 내부 오류"),
        ],
    )
    fun refreshTokens(
        httpRequest: HttpServletRequest,
        httpResponse: HttpServletResponse,
        @RequestHeader(HttpHeaders.USER_AGENT, required = false) userAgent: String?,
        @Parameter(description = "갱신에 사용할 refresh token 쿠키", required = false)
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
    @Operation(
        summary = "로그아웃",
        description = "서버 세션을 정리하고 인증 쿠키를 만료합니다. refresh_token이 없어도 성공합니다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "로그아웃 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "500", description = "서버 내부 오류"),
        ],
    )
    fun logout(
        @Parameter(description = "폐기할 refresh token 쿠키", required = false)
        @CookieValue(name = "\${auth.refresh-token.cookie.name}", required = false)
        refreshToken: String?,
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
