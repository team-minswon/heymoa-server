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
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseCookie
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.CookieValue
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

    @GetMapping("/v1/integrations/{provider}/authorize")
    fun authorize(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable provider: String,
    ): ResponseEntity<Void> {
        val result = startToolConnectionService(principal.userId, parseProvider(provider))
        return ResponseEntity.status(HttpStatus.FOUND)
            .header(HttpHeaders.SET_COOKIE, nonceCookie(result.nonce, Duration.ofMinutes(NONCE_TTL_MINUTES)).toString())
            .location(URI.create(result.authorizeUrl))
            .build()
    }

    @GetMapping("/v1/integrations/{provider}/callback")
    fun callback(
        @PathVariable provider: String,
        @RequestParam(required = false) code: String?,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) error: String?,
        @CookieValue(name = NONCE_COOKIE, required = false) nonce: String?,
    ): ResponseEntity<Void> {
        val status = try {
            require(error == null) { "provider가 오류를 반환했습니다: $error" }
            require(!code.isNullOrBlank() && !state.isNullOrBlank()) { "code/state가 없습니다." }
            val connected = completeToolConnectionService(state, nonce, code)
            "connected" to connected.name
        } catch (e: Exception) {
            log.warn("도구 연동 콜백 실패 (provider={}): {}", provider, e.message)
            "error" to provider.uppercase()
        }
        val redirect = UriComponentsBuilder.fromUriString(properties.webRedirectUri)
            .queryParam("provider", status.second)
            .queryParam("status", status.first)
            .encode()
            .build()
            .toUri()
        return ResponseEntity.status(HttpStatus.FOUND)
            .header(HttpHeaders.SET_COOKIE, nonceCookie("", Duration.ZERO).toString())
            .location(redirect)
            .build()
    }

    @DeleteMapping("/v1/integrations/{provider}")
    fun disconnect(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable provider: String,
    ): ResponseEntity<Void> {
        disconnectToolService(principal.userId, parseProvider(provider))
        return ResponseEntity.noContent().build()
    }

    @GetMapping("/v1/integrations")
    fun list(@AuthenticationPrincipal principal: UserPrincipal): ResponseEntity<AppResponse<ToolConnectionsResponse>> {
        val connections = ToolConnectionsResponse.from(getToolConnectionsService(principal.userId))
        return ResponseEntity.ok(AppResponse.success(connections))
    }

    private fun parseProvider(raw: String): ToolProvider = runCatching { ToolProvider.valueOf(raw.uppercase()) }
        .getOrElse { throw IllegalArgumentException("지원하지 않는 연동 provider입니다: $raw") }

    private fun nonceCookie(value: String, maxAge: Duration): ResponseCookie = ResponseCookie.from(NONCE_COOKIE, value)
        .httpOnly(true)
        .sameSite("Lax")
        .path("/v1/integrations")
        .maxAge(maxAge)
        .build()

    companion object {
        private const val NONCE_COOKIE = "integration_oauth_nonce"
        private const val NONCE_TTL_MINUTES = 10L
    }
}
