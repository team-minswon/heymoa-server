package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.shared.domain.Language
import jakarta.servlet.http.Cookie
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.util.*

@Component
class HttpCookieOAuth2AuthorizationRequestRepository(private val objectMapper: ObjectMapper) :
    AuthorizationRequestRepository<OAuth2AuthorizationRequest> {
    override fun loadAuthorizationRequest(request: HttpServletRequest): OAuth2AuthorizationRequest? {
        val state = request.getParameter("state")
        val candidates = request.cookies.orEmpty().filter {
            it.name == OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME || it.name == DESKTOP_AUTHORIZATION_REQUEST_COOKIE_NAME
        }
        if (state == null) {
            val web = candidates.firstOrNull { it.name == OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME }
            return web?.let { deserialize(it) }
        }
        return candidates.firstNotNullOfOrNull { cookie -> deserialize(cookie)?.takeIf { it.state == state } }
    }

    override fun saveAuthorizationRequest(
        authorizationRequest: OAuth2AuthorizationRequest,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ) {
        val ticket = request.getParameter("desktopTicket")
        val scopedRequest = if (ticket != null && Regex("[A-Za-z0-9_-]{43}").matches(ticket)) {
            OAuth2AuthorizationRequest.from(authorizationRequest).attributes { it["desktopTicket"] = ticket }.build()
        } else {
            authorizationRequest
        }
        val language = request.getParameter("language")?.takeIf { it == "ko" || it == "en" }
        val localizedRequest = OAuth2AuthorizationRequest.from(scopedRequest).attributes {
            if (language != null) it["language"] = language
        }.build()
        val cookieValue = serialize(localizedRequest)
        val desktop = scopedRequest.attributes["desktopTicket"] != null
        val cookieName = if (desktop) {
            DESKTOP_AUTHORIZATION_REQUEST_COOKIE_NAME
        } else {
            OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME
        }
        val cookie = Cookie(cookieName, cookieValue).apply {
            path = "/"
            isHttpOnly = true
            maxAge = OAUTH2_COOKIE_EXPIRE_SECONDS
            secure = request.isSecure
        }
        response.addCookie(cookie)

        if (desktop) return
        val normalizedReturnTo = normalizeReturnTo(request.getParameter(RETURN_TO))
        val returnToCookie = Cookie(OAUTH2_RETURN_TO_COOKIE_NAME, normalizedReturnTo).apply {
            path = "/"
            isHttpOnly = true
            maxAge = OAUTH2_COOKIE_EXPIRE_SECONDS
            secure = request.isSecure
        }
        response.addCookie(returnToCookie)
    }

    override fun removeAuthorizationRequest(
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): OAuth2AuthorizationRequest? {
        val authorizationRequest = this.loadAuthorizationRequest(request)
        if (authorizationRequest != null && authorizationRequest.state == request.getParameter("state")) {
            request.setAttribute(DESKTOP_REQUEST_ATTRIBUTE, authorizationRequest)
            if (authorizationRequest.attributes["desktopTicket"] != null) {
                deleteCookie(request, response, DESKTOP_AUTHORIZATION_REQUEST_COOKIE_NAME)
            } else {
                deleteCookie(request, response, OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME)
                deleteCookie(request, response, OAUTH2_RETURN_TO_COOKIE_NAME)
            }
        }
        return authorizationRequest
    }

    fun language(request: HttpServletRequest): Language? {
        val saved = (request.getAttribute(DESKTOP_REQUEST_ATTRIBUTE) as? OAuth2AuthorizationRequest)
            ?: loadAuthorizationRequest(request) ?: return null
        if (saved.state != request.getParameter("state")) return null
        return (saved.attributes["language"] as? String)?.takeIf { it == "ko" || it == "en" }?.let(Language::of)
    }

    fun loadReturnTo(request: HttpServletRequest): String {
        val rawReturnTo = request.cookies
            ?.firstOrNull { it.name == OAUTH2_RETURN_TO_COOKIE_NAME }
            ?.value
        return normalizeReturnTo(rawReturnTo)
    }

    private fun deleteCookie(request: HttpServletRequest, response: HttpServletResponse, name: String) {
        request.cookies?.forEach { cookie ->
            if (cookie.name == name) {
                response.addCookie(
                    Cookie(name, "").apply {
                        path = "/"
                        maxAge = 0
                        isHttpOnly = true
                        secure = request.isSecure
                    },
                )
            }
        }
    }

    private fun normalizeReturnTo(rawReturnTo: String?): String {
        if (rawReturnTo.isNullOrBlank()) return "/"
        if (!rawReturnTo.startsWith("/")) return "/"
        if (rawReturnTo.startsWith("//")) return "/"
        if (rawReturnTo.contains("\\") || rawReturnTo.contains("\u0000")) return "/"
        return rawReturnTo
    }

    private fun serialize(authorizationRequest: OAuth2AuthorizationRequest): String = try {
        val json = objectMapper.writeValueAsString(
            SerializableAuthorizationRequest.from(authorizationRequest),
        )
        Base64.getUrlEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))
    } catch (e: Exception) {
        throw IllegalArgumentException("OAuth2AuthorizationRequest 직렬화에 실패했습니다.", e)
    }

    private fun deserialize(cookie: Cookie): OAuth2AuthorizationRequest? = try {
        val jsonBytes = Base64.getUrlDecoder().decode(cookie.value)
        val json = String(jsonBytes, Charsets.UTF_8)
        objectMapper.readValue<SerializableAuthorizationRequest>(json)
            .toOAuth2AuthorizationRequest()
    } catch (e: Exception) {
        null
    }

    private data class SerializableAuthorizationRequest(
        val authorizationUri: String,
        val authorizationRequestUri: String,
        val clientId: String,
        val redirectUri: String?,
        val scopes: Set<String>,
        val state: String?,
        val additionalParameters: Map<String, Any?>,
        val attributes: Map<String, Any?>,
    ) {
        fun toOAuth2AuthorizationRequest(): OAuth2AuthorizationRequest = OAuth2AuthorizationRequest.authorizationCode()
            .authorizationUri(authorizationUri)
            .authorizationRequestUri(authorizationRequestUri)
            .clientId(clientId)
            .redirectUri(redirectUri)
            .scopes(scopes)
            .state(state)
            .additionalParameters {
                it.putAll(additionalParameters.withoutNullValues())
            }
            .attributes {
                it.putAll(attributes.withoutNullValues())
            }
            .build()

        companion object {
            fun from(authorizationRequest: OAuth2AuthorizationRequest): SerializableAuthorizationRequest =
                SerializableAuthorizationRequest(
                    authorizationUri = authorizationRequest.authorizationUri,
                    authorizationRequestUri = authorizationRequest.authorizationRequestUri,
                    clientId = authorizationRequest.clientId,
                    redirectUri = authorizationRequest.redirectUri,
                    scopes = authorizationRequest.scopes,
                    state = authorizationRequest.state,
                    additionalParameters = authorizationRequest.additionalParameters,
                    attributes = authorizationRequest.attributes,
                )

            private fun Map<String, Any?>.withoutNullValues(): Map<String, Any> = entries
                .mapNotNull { (key, value) -> value?.let { key to it } }
                .toMap()
        }
    }

    companion object {
        const val DESKTOP_REQUEST_ATTRIBUTE = "desktopOAuthAuthorizationRequest"
        private const val DESKTOP_AUTHORIZATION_REQUEST_COOKIE_NAME = "oauth2_desktop_auth_request"
        private const val OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME = "oauth2_auth_request"
        private const val OAUTH2_RETURN_TO_COOKIE_NAME = "oauth2_return_to"
        private const val OAUTH2_COOKIE_EXPIRE_SECONDS = 180
        private const val RETURN_TO = "returnTo"
    }
}
