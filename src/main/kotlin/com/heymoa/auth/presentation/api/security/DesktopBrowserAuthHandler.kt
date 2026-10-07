package com.heymoa.auth.presentation.api.security

import com.heymoa.auth.application.DesktopAuthHandler
import com.heymoa.common.domain.BaseException
import com.heymoa.common.presentation.api.security.oauth2.HttpCookieOAuth2AuthorizationRequestRepository
import com.heymoa.integration.application.StartToolConnectionService
import com.heymoa.integration.application.exception.InvalidDesktopAuthException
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

    fun success(ticket: String, userId: String, response: HttpServletResponse): String {
        val result = try {
            handler.authenticate(ticket, userId)
        } catch (exception: Exception) {
            logFailure("authenticate", exception)
            return failure(ticket)
        }
        if (result.workspaceId != null && result.provider != null) {
            return try {
                val started = startToolConnectionService(result.workspaceId, userId, result.provider, desktop = true)
                val state =
                    UriComponentsBuilder.fromUriString(started.authorizeUrl).build().queryParams.getFirst("state")
                        ?: throw InvalidDesktopAuthException()
                handler.awaitProvider(ticket, state)
                response.addHeader(
                    HttpHeaders.SET_COOKIE,
                    ResponseCookie.from("$PROVIDER_NONCE_COOKIE_PREFIX${result.provider.name}", started.nonce)
                        .httpOnly(
                            true,
                        ).secure(
                            true,
                        ).sameSite("Lax").path("/v1/integrations").maxAge(Duration.ofMinutes(10)).build().toString(),
                )
                started.authorizeUrl
            } catch (exception: Exception) {
                logFailure("start_provider", exception)
                failure(ticket)
            }
        }
        return callback(result, "success")
    }

    fun failure(ticket: String): String {
        val result = handler.fail(ticket) ?: return "app.heymoa:/auth/callback?error=invalid_flow"
        return callback(result, "error")
    }

    private fun logFailure(operation: String, exception: Exception) {
        if (exception is BaseException && !exception.logsStackTrace) {
            log.info("Desktop OAuth 거부: operation={}, exception={}", operation, exception.javaClass.simpleName)
        } else {
            log.warn("Desktop OAuth 실패: operation={}, exception={}", operation, exception.javaClass.simpleName)
        }
    }

    companion object {
        const val PROVIDER_NONCE_COOKIE_PREFIX = "integration_desktop_oauth_nonce_"

        fun callback(result: DesktopAuthHandler.BrowserResult, status: String): String {
            val builder = UriComponentsBuilder.fromUri(
                URI.create(
                    if (result.provider ==
                        null
                    ) {
                        "app.heymoa:/auth/callback"
                    } else {
                        "app.heymoa:/integrations/callback"
                    },
                ),
            )
                .queryParam("state", result.state)
            if (result.provider !=
                null
            ) {
                builder.queryParam("provider", result.provider.name).queryParam("status", status)
            } else if (status == "success") {
                builder.queryParam("code", result.code)
            } else {
                builder.queryParam("error", "authentication_failed")
            }
            return builder.build().toUriString()
        }
    }
}
