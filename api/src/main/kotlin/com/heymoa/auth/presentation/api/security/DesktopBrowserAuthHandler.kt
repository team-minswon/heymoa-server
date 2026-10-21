package com.heymoa.auth.presentation.api.security

import com.heymoa.auth.application.DesktopAuthHandler
import com.heymoa.common.presentation.api.security.oauth2.HttpCookieOAuth2AuthorizationRequestRepository
import com.heymoa.integration.application.DesktopConnectionPort
import com.heymoa.integration.application.StartToolConnectionService
import com.heymoa.integration.application.dto.DesktopConnectionClaim
import com.heymoa.integration.application.exception.InvalidDesktopAuthException
import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.domain.Language
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI
import java.time.Duration

@Component
class DesktopBrowserAuthHandler(
    private val handler: DesktopAuthHandler,
    private val startToolConnectionService: StartToolConnectionService,
    private val authorizationRequests: HttpCookieOAuth2AuthorizationRequestRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun ticket(request: HttpServletRequest): String? {
        val saved = (
            request.getAttribute(HttpCookieOAuth2AuthorizationRequestRepository.DESKTOP_REQUEST_ATTRIBUTE)
                as? OAuth2AuthorizationRequest
            ) ?: authorizationRequests.loadAuthorizationRequest(request) ?: return null
        if (saved.state != request.getParameter("state")) return null
        return saved.attributes["desktopTicket"] as? String
    }

    fun success(ticket: String, userId: String, response: HttpServletResponse): Target {
        val result = try {
            handler.authenticate(ticket, userId)
        } catch (exception: Exception) {
            logFailure("authenticate", exception)
            return failure(ticket)
        }
        // 다른 모듈의 공개 프로퍼티는 스마트 캐스트가 안 돼 지역 변수로 받는다
        val workspaceId = result.workspaceId
        val provider = result.provider
        if (workspaceId != null && provider != null) {
            return try {
                val started = startToolConnectionService(workspaceId, userId, provider, desktop = true)
                val state =
                    UriComponentsBuilder.fromUriString(started.authorizeUrl).build().queryParams.getFirst("state")
                        ?: throw InvalidDesktopAuthException()
                handler.awaitProvider(ticket, state)
                response.addHeader(
                    HttpHeaders.SET_COOKIE,
                    ResponseCookie.from("$PROVIDER_NONCE_COOKIE_PREFIX${provider.name}", started.nonce)
                        .httpOnly(
                            true,
                        ).secure(
                            true,
                        ).sameSite("Lax").path("/v1/integrations").maxAge(Duration.ofMinutes(10)).build().toString(),
                )
                Target(started.authorizeUrl, result.language)
            } catch (exception: Exception) {
                logFailure("start_provider", exception)
                failure(ticket)
            }
        }
        return Target(callback(result, "success"), result.language)
    }

    fun failure(ticket: String): Target {
        val result = handler.fail(ticket) ?: return Target("app.heymoa:/auth/callback?error=invalid_flow", null)
        return Target(callback(result, "error"), result.language)
    }

    /** 브라우저를 보낼 곳과, 앱 콜백이면 완료 화면을 그릴 언어(흐름에 저장된 값, 없으면 null). */
    data class Target(val url: String, val language: Language?)

    private fun logFailure(operation: String, exception: Exception) {
        if (exception is BaseException && !exception.logsStackTrace) {
            log.info("Desktop OAuth 거부: operation={}, exception={}", operation, exception.javaClass.simpleName)
        } else {
            log.warn("Desktop OAuth 실패: operation={}, exception={}", operation, exception.javaClass.simpleName)
        }
    }

    companion object {
        const val PROVIDER_NONCE_COOKIE_PREFIX = DesktopConnectionPort.PROVIDER_NONCE_COOKIE_PREFIX

        fun callback(result: DesktopAuthHandler.BrowserResult, status: String): String {
            val provider = result.provider
            if (provider != null) {
                return DesktopConnectionClaim(result.state, provider).callbackUri(status)
            }
            val builder = UriComponentsBuilder.fromUri(URI.create("app.heymoa:/auth/callback"))
                .queryParam("state", result.state)
            if (status == "success") {
                builder.queryParam("code", result.code)
            } else {
                builder.queryParam("error", "authentication_failed")
            }
            return builder.build().toUriString()
        }
    }
}
