package com.realillust.common.presentation.security

import jakarta.servlet.http.Cookie
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.util.Base64

@Component
class HttpCookieOAuth2AuthorizationRequestRepository(
    private val objectMapper: ObjectMapper
) : AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

    companion object {
        const val OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME = "oauth2_auth_request"
        private const val COOKIE_EXPIRE_SECONDS = 180
    }

    override fun loadAuthorizationRequest(request: HttpServletRequest): OAuth2AuthorizationRequest? {
        val cookie = request.cookies?.firstOrNull { it.name == OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME }
        return cookie?.let { deserialize(it) }
    }

    override fun saveAuthorizationRequest(
        authorizationRequest: OAuth2AuthorizationRequest,
        request: HttpServletRequest,
        response: HttpServletResponse
    ) {
        val cookieValue = serialize(authorizationRequest)
        val cookie = Cookie(OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME, cookieValue).apply {
            path = "/"
            isHttpOnly = true
            maxAge = COOKIE_EXPIRE_SECONDS
            secure = request.isSecure
        }
        response.addCookie(cookie)
    }

    override fun removeAuthorizationRequest(
        request: HttpServletRequest,
        response: HttpServletResponse
    ): OAuth2AuthorizationRequest? {
        val authorizationRequest = this.loadAuthorizationRequest(request)
        if (authorizationRequest != null) {
            deleteCookie(request, response, OAUTH2_AUTHORIZATION_REQUEST_COOKIE_NAME)
        }
        return authorizationRequest
    }

    private fun serialize(authorizationRequest: OAuth2AuthorizationRequest): String {
        return try {
            val json = objectMapper.writeValueAsString(authorizationRequest)
            Base64.getUrlEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))
        } catch (e: Exception) {
            throw IllegalArgumentException("Failed to serialize OAuth2AuthorizationRequest", e)
        }
    }

    private fun deserialize(cookie: Cookie): OAuth2AuthorizationRequest? {
        return try {
            val jsonBytes = Base64.getUrlDecoder().decode(cookie.value)
            val json = String(jsonBytes, Charsets.UTF_8)
            objectMapper.readValue(json, OAuth2AuthorizationRequest::class.java)
        } catch (e: Exception) {
            null
        }
    }

    private fun deleteCookie(request: HttpServletRequest, response: HttpServletResponse, name: String) {
        request.cookies?.forEach { cookie ->
            if (cookie.name == name) {
                cookie.value = ""
                cookie.path = "/"
                cookie.maxAge = 0
                response.addCookie(cookie)
            }
        }
    }
}
