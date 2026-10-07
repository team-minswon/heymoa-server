package com.heymoa.integration.presentation.api

import com.heymoa.auth.application.DesktopAuthHandler
import com.heymoa.auth.presentation.api.dto.DesktopAuthorizeResponse
import com.heymoa.auth.presentation.api.dto.DesktopConnectionTicketRequest
import com.heymoa.auth.presentation.api.security.DesktopBrowserAuthHandler
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.integration.application.CompleteToolConnectionService
import com.heymoa.integration.application.DisconnectToolService
import com.heymoa.integration.application.GetToolConnectionsService
import com.heymoa.integration.application.OAuthStateHandler
import com.heymoa.integration.application.StartToolConnectionService
import com.heymoa.integration.application.exception.InvalidDesktopAuthException
import com.heymoa.integration.application.exception.InvalidOAuthStateException
import com.heymoa.integration.application.exception.UnsupportedToolProviderException
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.IntegrationProperties
import com.heymoa.integration.presentation.api.dto.ToolConnectionsResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseCookie
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI
import java.time.Duration

@RestController
class IntegrationController(
    private val startToolConnectionService: StartToolConnectionService,
    private val completeToolConnectionService: CompleteToolConnectionService,
    private val disconnectToolService: DisconnectToolService,
    private val getToolConnectionsService: GetToolConnectionsService,
    private val properties: IntegrationProperties,
    private val desktopAuthHandler: DesktopAuthHandler,
    private val oAuthStateHandler: OAuthStateHandler,
    @Value("\${app.api.base-url}") private val apiBaseUrl: String,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @PostMapping("/v1/workspaces/{workspaceId}/integrations/{provider}/desktop-ticket")
    fun desktopTicket(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable provider: String,
        @Valid @RequestBody body: DesktopConnectionTicketRequest,
    ): ResponseEntity<AppResponse<DesktopAuthorizeResponse>> {
        val ticket = desktopAuthHandler.start(body.state, null, principal.userId, workspaceId, parseProvider(provider))
        return ResponseEntity.ok(
            AppResponse.success(DesktopAuthorizeResponse("$apiBaseUrl/v1/auth/desktop/authorize?ticket=$ticket")),
        )
    }

    @GetMapping("/v1/workspaces/{workspaceId}/integrations/{provider}/authorize")
    fun authorize(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable provider: String,
    ): ResponseEntity<Void> {
        val result = startToolConnectionService(workspaceId, principal.userId, parseProvider(provider))
        val cookie = nonceCookie(nonceCookieName(provider), result.nonce, Duration.ofMinutes(NONCE_TTL_MINUTES))
        return ResponseEntity.status(HttpStatus.FOUND)
            .header(HttpHeaders.SET_COOKIE, cookie.toString())
            .location(URI.create(result.authorizeUrl))
            .build()
    }

    @GetMapping("/v1/integrations/{provider}/callback")
    fun callback(
        @PathVariable provider: String,
        @RequestParam(required = false) code: String?,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) error: String?,
        request: HttpServletRequest,
    ): ResponseEntity<Void> {
        val desktop = !state.isNullOrBlank() && (
            runCatching { oAuthStateHandler.isDesktop(state) }.getOrDefault(false)
            )
        val nonce = request.cookies?.firstOrNull { it.name == nonceCookieName(provider, desktop) }?.value
        val desktopResult = if (desktop) {
            // 쿠키 nonce 검증 뒤에만 Desktop flow를 소비한다. 임의 콜백으로 정상 흐름을 지울 수 없다.
            runCatching {
                val decoded = oAuthStateHandler.verify(state, nonce)
                if (decoded.provider !=
                    parseProvider(provider)
                ) {
                    throw InvalidDesktopAuthException()
                }
                desktopAuthHandler.claimProvider(state, decoded.provider)
                    ?: throw InvalidDesktopAuthException()
            }.getOrElse { exception ->
                if (exception !is InvalidDesktopAuthException && exception !is InvalidOAuthStateException &&
                    exception !is UnsupportedToolProviderException
                ) {
                    val known = ToolProvider.entries.firstOrNull { it.name.equals(provider, ignoreCase = true) }
                    log.warn(
                        "Desktop 연동 콜백 실패: operation={}, provider={}, exception={}",
                        "claim_provider",
                        known?.name ?: "unknown",
                        exception.javaClass.simpleName,
                    )
                }
                return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(properties.webRedirectUri)).build()
            }
        } else {
            null
        }
        val outcome = runCatching {
            require(error == null) { "provider가 오류를 반환했습니다: $error" }
            require(!code.isNullOrBlank() && !state.isNullOrBlank()) { "code/state가 없습니다." }
            completeToolConnectionService(state, nonce, code)
        }
        val (status, providerName) = outcome.fold(
            onSuccess = { "connected" to it.name },
            onFailure = {
                // provider 가 보낸 error 문자열과 경로의 provider 원문은 외부 입력이라 싣지 않는다. 알려진 provider 이름만 남긴다.
                val known = ToolProvider.entries.firstOrNull { p -> p.name.equals(provider, ignoreCase = true) }
                log.warn(
                    "도구 연동 콜백 실패: provider={}, reason={}, exception={}",
                    known?.name ?: "unknown",
                    if (error != null) "provider_error" else "callback_failed",
                    it.javaClass.simpleName,
                )
                "error" to provider.uppercase()
            },
        )
        if (desktopResult != null) {
            return ResponseEntity.status(HttpStatus.FOUND)
                .header(
                    HttpHeaders.SET_COOKIE,
                    nonceCookie(nonceCookieName(provider, desktop), "", Duration.ZERO).toString(),
                )
                .location(
                    URI.create(
                        DesktopBrowserAuthHandler.callback(
                            desktopResult,
                            if (outcome.isSuccess) "success" else "error",
                        ),
                    ),
                )
                .build()
        }
        val redirect = UriComponentsBuilder.fromUriString(properties.webRedirectUri)
            .queryParam("provider", providerName)
            .queryParam("status", status)
            .encode()
            .build()
            .toUri()
        val builder = ResponseEntity.status(HttpStatus.FOUND).location(redirect)
        // state/nonce 검증·소비에 성공한 경우에만 nonce 쿠키를 만료시킨다.
        // (미인증 콜백이 ?error= 로 진행 중인 남의 nonce 쿠키를 지우지 못하게 한다)
        if (outcome.isSuccess) {
            builder.header(
                HttpHeaders.SET_COOKIE,
                nonceCookie(nonceCookieName(provider), "", Duration.ZERO).toString(),
            )
        }
        return builder.build()
    }

    @DeleteMapping("/v1/workspaces/{workspaceId}/integrations/{provider}")
    fun disconnect(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable provider: String,
    ): ResponseEntity<Void> {
        disconnectToolService(workspaceId, principal.userId, parseProvider(provider))
        return ResponseEntity.noContent().build()
    }

    @GetMapping("/v1/workspaces/{workspaceId}/integrations")
    fun list(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
    ): ResponseEntity<AppResponse<ToolConnectionsResponse>> {
        val integrations = ToolConnectionsResponse.from(getToolConnectionsService(workspaceId, principal.userId))
        return ResponseEntity.ok(AppResponse.success(integrations))
    }

    private fun parseProvider(raw: String): ToolProvider = runCatching { ToolProvider.valueOf(raw.uppercase()) }
        .getOrElse { throw UnsupportedToolProviderException() }

    // provider별로 쿠키를 분리해 동시 연동(여러 탭/여러 provider)이 서로의 nonce를 덮어쓰지 않게 한다.
    private fun nonceCookieName(provider: String, desktop: Boolean = false): String =
        "${if (desktop) DesktopBrowserAuthHandler.PROVIDER_NONCE_COOKIE_PREFIX else NONCE_COOKIE_PREFIX}${provider.uppercase()}"

    private fun nonceCookie(name: String, value: String, maxAge: Duration): ResponseCookie =
        ResponseCookie.from(name, value)
            .httpOnly(true)
            .sameSite("Lax")
            .path("/v1/integrations")
            .maxAge(maxAge)
            .build()

    companion object {
        private const val NONCE_COOKIE_PREFIX = "integration_oauth_nonce_"
        private const val NONCE_TTL_MINUTES = 10L
    }
}
