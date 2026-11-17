package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.auth.application.OAuth2LoginService
import com.heymoa.auth.application.ResolveOAuthUserHandler
import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.presentation.api.AuthCookieWriter
import com.heymoa.auth.presentation.api.security.DesktopAuthCompletionPage
import com.heymoa.auth.presentation.api.security.DesktopBrowserAuthHandler
import com.heymoa.common.presentation.api.clientIpOf
import com.heymoa.shared.infra.AuthProperties
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder
import java.net.URLEncoder
import java.sql.SQLException

@Component
class OAuth2AuthenticationSuccessHandler(
    private val oauth2LoginService: OAuth2LoginService,
    private val authCookieWriter: AuthCookieWriter,
    private val authProperties: AuthProperties,
    private val cookieOAuth2AuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository,
    private val desktopBrowserAuthHandler: DesktopBrowserAuthHandler,
    private val resolveOAuthUserHandler: ResolveOAuthUserHandler,
) : SimpleUrlAuthenticationSuccessHandler() {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun onAuthenticationSuccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authentication: Authentication,
    ) {
        val oauth2Authentication = authentication as OAuth2AuthenticationToken
        try {
            handleAuthenticationSuccess(request, response, oauth2Authentication)
        } catch (e: Exception) {
            val cause = generateSequence<Throwable>(e) { it.cause }.last()
            log.error(
                "OAuth 로그인 처리 실패: provider={}, exception={}, method={}, uri={}, cause={}, sqlState={}",
                oauth2Authentication.authorizedClientRegistrationId,
                e.javaClass.simpleName,
                request.method,
                request.requestURI,
                cause.javaClass.simpleName,
                (cause as? SQLException)?.sqlState,
            )
            if (!response.isCommitted) {
                redirectStrategy.sendRedirect(request, response, authProperties.google.failureRedirectUri)
            }
        }
    }

    private fun handleAuthenticationSuccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        oauth2Authentication: OAuth2AuthenticationToken,
    ) {
        val oauth2User = oauth2Authentication.principal
        val provider = AccountProvider.valueOf(oauth2Authentication.authorizedClientRegistrationId.uppercase())

        val ipAddress = clientIpOf(request)
        val userAgent = request.getHeader(HttpHeaders.USER_AGENT)

        val command = OAuth2LoginCommand(
            provider = provider,
            providerAccountId = oauth2User.attributes["sub"] as String,
            email = oauth2User.attributes["email"] as String?
                ?: throw IllegalArgumentException("인증에 필요한 이메일이 없습니다."),
            name = oauth2User.attributes["name"] as String? ?: "Anonymous User",
            image = oauth2User.attributes["picture"] as String?,
            ipAddress = ipAddress,
            userAgent = userAgent,
            language = cookieOAuth2AuthorizationRequestRepository.language(request),
        )
        val desktopTicket = desktopBrowserAuthHandler.ticket(request)
        if (desktopTicket != null) {
            val target = desktopBrowserAuthHandler.success(
                desktopTicket,
                resolveOAuthUserHandler.resolve(command).userId,
                response,
            )
            if (DesktopAuthCompletionPage.write(response, target.url, target.language)) return
            redirectStrategy.sendRedirect(
                request,
                response,
                target.url,
            )
            return
        }

        val result = oauth2LoginService(command)
        val returnTo = cookieOAuth2AuthorizationRequestRepository.loadReturnTo(request)
        // UriUtils 는 `+` 를 남기는데 web(URLSearchParams)은 `+` 를 공백으로 읽어, 쿼리를 품은 returnTo 를 폼 인코딩으로 감쌉니다
        val callback = UriComponentsBuilder
            .fromUriString(authProperties.google.successRedirectUri)
            .path("/auth/callback")
            .queryParam("returnTo", URLEncoder.encode(returnTo, Charsets.UTF_8))
        if (result.newUser) callback.queryParam("signup", "1")
        val redirectUri = callback.build(true).toUriString()

        response.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createAccessTokenCookie(accessToken = result.accessToken).toString(),
        )
        response.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createRefreshTokenCookie(refreshToken = result.refreshToken).toString(),
        )

        redirectStrategy.sendRedirect(request, response, redirectUri)
    }
}
