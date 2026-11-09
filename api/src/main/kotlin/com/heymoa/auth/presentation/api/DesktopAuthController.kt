package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.DesktopAuthHandler
import com.heymoa.auth.infra.DesktopLoginAdmission
import com.heymoa.auth.presentation.api.dto.DesktopAuthorizeResponse
import com.heymoa.auth.presentation.api.dto.DesktopLoginExchangeRequest
import com.heymoa.auth.presentation.api.dto.DesktopLoginStartRequest
import com.heymoa.auth.presentation.api.dto.RefreshTokensResponse
import com.heymoa.auth.presentation.api.security.DesktopBrowserAuthHandler
import com.heymoa.common.presentation.api.clientIpOf
import com.heymoa.common.presentation.api.response.AppResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.net.URI

@RestController
class DesktopAuthController(
    private val handler: DesktopAuthHandler,
    private val admission: DesktopLoginAdmission,
    private val cookies: AuthCookieWriter,
    @Value("\${app.api.base-url}") private val apiBaseUrl: String,
) {
    @PostMapping("/v1/auth/desktop/start")
    fun start(
        @Valid @RequestBody body: DesktopLoginStartRequest,
        request: HttpServletRequest,
    ): ResponseEntity<AppResponse<DesktopAuthorizeResponse>> {
        admission.admit(clientIpOf(request))
        val ticket = handler.start(body.state, body.codeChallenge, language = body.toLanguage())
        return ResponseEntity.ok(
            AppResponse.success(DesktopAuthorizeResponse("$apiBaseUrl/v1/auth/desktop/authorize?ticket=$ticket")),
        )
    }

    @GetMapping("/v1/auth/desktop/authorize")
    fun authorize(@RequestParam ticket: String): ResponseEntity<Void> {
        val language = handler.launch(ticket)?.let { "&language=${it.code}" }.orEmpty()
        return ResponseEntity.status(HttpStatus.FOUND)
            .location(URI.create("$apiBaseUrl/v1/auth/oauth2/authorize/google?desktopTicket=$ticket$language"))
            .build()
    }

    @PostMapping("/v1/auth/desktop/exchange")
    fun exchange(
        @Valid @RequestBody body: DesktopLoginExchangeRequest,
        request: HttpServletRequest,
    ): ResponseEntity<AppResponse<RefreshTokensResponse>> {
        val result = handler.exchange(
            body.code,
            body.state,
            body.codeVerifier,
            clientIpOf(request),
            request.getHeader(HttpHeaders.USER_AGENT),
        )
        return ResponseEntity.ok()
            .header(
                HttpHeaders.SET_COOKIE,
                cookies.createAccessTokenCookie(result.accessToken).toString(),
                cookies.createRefreshTokenCookie(result.refreshToken).toString(),
            )
            .body(AppResponse.success(RefreshTokensResponse("데스크톱 로그인이 완료되었습니다.")))
    }
}
