package com.heymoa.integration.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.integration.application.CompleteToolConnectionService
import com.heymoa.integration.application.DisconnectToolService
import com.heymoa.integration.application.GetToolConnectionsService
import com.heymoa.integration.application.StartToolConnectionService
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.IntegrationProperties
import com.heymoa.integration.presentation.api.dto.ToolConnectionsResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.constraints.Size
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseCookie
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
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
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @GetMapping("/v1/workspaces/{workspaceId}/integrations/{provider}/authorize")
    fun authorize(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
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
        val nonce = request.cookies?.firstOrNull { it.name == nonceCookieName(provider) }?.value
        val outcome = runCatching {
            require(error == null) { "provider가 오류를 반환했습니다: $error" }
            require(!code.isNullOrBlank() && !state.isNullOrBlank()) { "code/state가 없습니다." }
            completeToolConnectionService(state, nonce, code)
        }
        val (status, providerName) = outcome.fold(
            onSuccess = { "connected" to it.name },
            onFailure = {
                log.warn("도구 연동 콜백 실패 (provider={}): {}", provider, it.message)
                "error" to provider.uppercase()
            },
        )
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
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable provider: String,
    ): ResponseEntity<Void> {
        disconnectToolService(workspaceId, principal.userId, parseProvider(provider))
        return ResponseEntity.noContent().build()
    }

    @GetMapping("/v1/workspaces/{workspaceId}/integrations")
    fun list(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<AppResponse<ToolConnectionsResponse>> {
        val integrations = ToolConnectionsResponse.from(getToolConnectionsService(workspaceId, principal.userId))
        return ResponseEntity.ok(AppResponse.success(integrations))
    }

    private fun parseProvider(raw: String): ToolProvider = runCatching { ToolProvider.valueOf(raw.uppercase()) }
        .getOrElse { throw IllegalArgumentException("지원하지 않는 연동 provider입니다: $raw") }

    // provider별로 쿠키를 분리해 동시 연동(여러 탭/여러 provider)이 서로의 nonce를 덮어쓰지 않게 한다.
    private fun nonceCookieName(provider: String): String = "$NONCE_COOKIE_PREFIX${provider.uppercase()}"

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
