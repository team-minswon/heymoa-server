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
import org.springframework.http.HttpHeaders
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder
import java.net.URLEncoder

@Component
class OAuth2AuthenticationSuccessHandler(
    private val oauth2LoginService: OAuth2LoginService,
    private val authCookieWriter: AuthCookieWriter,
    private val authProperties: AuthProperties,
    private val cookieOAuth2AuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository,
    private val desktopBrowserAuthHandler: DesktopBrowserAuthHandler,
    private val resolveOAuthUserHandler: ResolveOAuthUserHandler,
) : SimpleUrlAuthenticationSuccessHandler() {
    override fun onAuthenticationSuccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authentication: Authentication,
    ) {
        val oauth2Authentication = authentication as OAuth2AuthenticationToken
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
        )
        val desktopTicket = desktopBrowserAuthHandler.ticket(request)
        if (desktopTicket != null) {
            val target = desktopBrowserAuthHandler.success(
                desktopTicket,
                resolveOAuthUserHandler.resolve(command),
                response,
            )
            if (DesktopAuthCompletionPage.write(response, target)) return
            redirectStrategy.sendRedirect(
                request,
                response,
                target,
            )
            return
        }

        val result = oauth2LoginService(command)
        val returnTo = cookieOAuth2AuthorizationRequestRepository.loadReturnTo(request)
        // returnTo 는 쿼리를 품은 주소일 수 있다(외부 에이전트 인가 요청 `/oauth/authorize?a=…&b=…`, APP-885).
        // 인코딩 없이 붙이면 `&` 뒤가 콜백의 다른 파라미터로 갈라져 잘린다. 쿼리 값 인코딩(UriUtils)은 `+` 를 남기는데
        // web(URLSearchParams)은 `+` 를 공백으로 읽으므로 폼 인코딩으로 전부 감싼다
        val redirectUri = UriComponentsBuilder
            .fromUriString(authProperties.google.successRedirectUri)
            .path("/auth/callback")
            .queryParam("returnTo", URLEncoder.encode(returnTo, Charsets.UTF_8))
            .build(true)
            .toUriString()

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
