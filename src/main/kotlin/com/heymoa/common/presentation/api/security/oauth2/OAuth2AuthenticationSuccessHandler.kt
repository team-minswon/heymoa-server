package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.auth.application.OAuth2LoginService
import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.application.dto.OAuth2LoginResult
import com.heymoa.auth.application.exception.EmailAlreadyRegisteredException
import com.heymoa.auth.application.exception.GoogleEmailNotVerifiedException
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.presentation.api.AuthCookieWriter
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.security.AuthProperties
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder

@Component
class OAuth2AuthenticationSuccessHandler(
    private val oauth2LoginService: OAuth2LoginService,
    private val authCookieWriter: AuthCookieWriter,
    private val authProperties: AuthProperties,
    private val cookieOAuth2AuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository,
    private val failureRedirectHandler: OAuth2FailureRedirectHandler,
) : SimpleUrlAuthenticationSuccessHandler() {
    override fun onAuthenticationSuccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authentication: Authentication,
    ) {
        val returnTo = cookieOAuth2AuthorizationRequestRepository.loadReturnTo(request)
        val command = createCommand(request, authentication, returnTo)
        val result = try {
            oauth2LoginService(command)
        } catch (_: GoogleEmailNotVerifiedException) {
            failureRedirectHandler.redirect(request, response, AppErrorType.GOOGLE_EMAIL_NOT_VERIFIED)
            return
        } catch (_: EmailAlreadyRegisteredException) {
            failureRedirectHandler.redirect(request, response, AppErrorType.EMAIL_ALREADY_REGISTERED)
            return
        }

        when (result) {
            is OAuth2LoginResult.Authenticated -> handleAuthenticated(request, response, result)
            is OAuth2LoginResult.SignupRequired -> handleSignupRequired(request, response, result)
        }
    }

    private fun createCommand(
        request: HttpServletRequest,
        authentication: Authentication,
        returnTo: String,
    ): OAuth2LoginCommand {
        val oauth2Authentication = authentication as OAuth2AuthenticationToken
        val oauth2User = oauth2Authentication.principal
        val provider = AccountProvider.valueOf(oauth2Authentication.authorizedClientRegistrationId.uppercase())
        return OAuth2LoginCommand(
            provider = provider,
            providerAccountId = oauth2User.attributes["sub"] as String,
            email = oauth2User.attributes["email"] as String?
                ?: throw IllegalArgumentException("인증에 필요한 이메일이 없습니다."),
            emailVerified = oauth2User.attributes["email_verified"] == true,
            name = oauth2User.attributes["name"] as String? ?: "Anonymous User",
            image = oauth2User.attributes["picture"] as String?,
            ipAddress = getClientIp(request),
            userAgent = request.getHeader(HttpHeaders.USER_AGENT),
            returnTo = returnTo,
        )
    }

    private fun handleAuthenticated(
        request: HttpServletRequest,
        response: HttpServletResponse,
        result: OAuth2LoginResult.Authenticated,
    ) {
        response.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createAccessTokenCookie(result.accessToken).toString(),
        )
        response.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createRefreshTokenCookie(result.refreshToken).toString(),
        )
        val redirectUri = UriComponentsBuilder
            .fromUriString(authProperties.google.successRedirectUri)
            .path("/auth/callback")
            .queryParam("returnTo", result.returnTo)
            .build()
            .encode()
            .toUriString()
        redirectStrategy.sendRedirect(request, response, redirectUri)
    }

    private fun handleSignupRequired(
        request: HttpServletRequest,
        response: HttpServletResponse,
        result: OAuth2LoginResult.SignupRequired,
    ) {
        response.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createSignupTicketCookie(result.signupTicket).toString(),
        )
        val redirectUri = UriComponentsBuilder
            .fromUriString(authProperties.google.successRedirectUri)
            .path(result.redirectPath)
            .build()
            .toUriString()
        redirectStrategy.sendRedirect(request, response, redirectUri)
    }

    private fun getClientIp(request: HttpServletRequest): String {
        val xff = request.getHeader("X-Forwarded-For")
        if (!xff.isNullOrBlank()) {
            return xff.split(",")[0].trim()
        }
        return request.remoteAddr
    }
}
