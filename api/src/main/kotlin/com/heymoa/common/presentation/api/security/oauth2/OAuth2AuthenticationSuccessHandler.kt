package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.auth.application.IssueReauthProofService
import com.heymoa.auth.application.OAuth2LoginService
import com.heymoa.auth.application.ResolveOAuthUserHandler
import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.presentation.api.AuthCookieWriter
import com.heymoa.auth.presentation.api.security.DesktopAuthCompletionPage
import com.heymoa.auth.presentation.api.security.DesktopBrowserAuthHandler
import com.heymoa.common.presentation.api.clientIpOf
import com.heymoa.common.presentation.api.security.ReauthProofCookies
import com.heymoa.shared.domain.ReauthPurpose
import com.heymoa.shared.infra.AuthProperties
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.security.oauth2.core.user.OAuth2User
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
    private val issueReauthProof: IssueReauthProofService,
    private val reauthProofCookies: ReauthProofCookies,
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
            throw e
        }
    }

    private fun handleAuthenticationSuccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        oauth2Authentication: OAuth2AuthenticationToken,
    ) {
        val oauth2User = oauth2Authentication.principal
        val provider = AccountProvider.valueOf(oauth2Authentication.authorizedClientRegistrationId.uppercase())
        val authorizationRequest = request.getAttribute(
            HttpCookieOAuth2AuthorizationRequestRepository.DESKTOP_REQUEST_ATTRIBUTE,
        )
            as? OAuth2AuthorizationRequest
        val reauthPurpose = (
            authorizationRequest?.attributes?.get(
                ReauthAuthorizationRequestResolver.PURPOSE_ATTRIBUTE,
            ) as? String
            )
            ?.let(ReauthPurpose::valueOf)
        if (reauthPurpose != null) {
            val startedBy = authorizationRequest?.attributes?.get(
                ReauthAuthorizationRequestResolver.USER_ATTRIBUTE,
            ) as? String
            return completeReauth(request, response, provider, oauth2User, reauthPurpose, startedBy)
        }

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
        // returnTo 는 쿼리를 품은 주소일 수 있다(외부 에이전트 인가 요청 `/oauth/authorize?a=…&b=…`, APP-885).
        // 인코딩 없이 붙이면 `&` 뒤가 콜백의 다른 파라미터로 갈라져 잘린다. 쿼리 값 인코딩(UriUtils)은 `+` 를 남기는데
        // web(URLSearchParams)은 `+` 를 공백으로 읽으므로 폼 인코딩으로 전부 감싼다
        val callback = UriComponentsBuilder
            .fromUriString(authProperties.google.successRedirectUri)
            .path("/auth/callback")
            .queryParam("returnTo", URLEncoder.encode(returnTo, Charsets.UTF_8))
        // oauth2LoginService 가 바깥 트랜잭션이라 이 줄에 닿았다면 가입은 이미 커밋됐다 — 동시 첫 로그인에서 롤백된 쪽은
        // 여기 오기 전에 예외로 끝난다. 그래서 newUser 를 커밋 뒤 값으로 믿어도 된다.
        // 신규 가입에만 붙인다 — web 이 광고 전환(GA4 sign_up)을 한 번 보내는 표식(APP-1249)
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

    /**
     * 재로그인 왕복의 끝(PRO-69, APP-1378). 세션은 새로 만들지 않는다 — 이미 로그인한 사람이 「본인이 맞다」를 증명하는 왕복이다.
     * 통과하면 증명을 HttpOnly 쿠키로 내리고 `returnTo` 로 돌려보낸다. 결과는 `reauth=ok|failed`(실패면 `reason`)로만 알린다 —
     * 증명 원문은 주소에 싣지 않는다.
     */
    private fun completeReauth(
        request: HttpServletRequest,
        response: HttpServletResponse,
        provider: AccountProvider,
        oauth2User: OAuth2User,
        purpose: ReauthPurpose,
        startedBy: String?,
    ) {
        val outcome = if (startedBy == null) {
            IssueReauthProofService.Outcome.Rejected(REAUTH_NOT_SIGNED_IN)
        } else {
            issueReauthProof(
                IssueReauthProofService.Command(
                    provider = provider,
                    providerAccountId = oauth2User.attributes["sub"] as String,
                    expectedUserId = startedBy,
                    purpose = purpose,
                    authTime = (oauth2User as? OidcUser)?.authenticatedAt,
                ),
            )
        }
        val returnTo = cookieOAuth2AuthorizationRequestRepository.loadReturnTo(request)
        val target = UriComponentsBuilder.fromUriString(authProperties.google.successRedirectUri + returnTo)
        when (outcome) {
            is IssueReauthProofService.Outcome.Issued -> {
                response.addHeader(
                    HttpHeaders.SET_COOKIE,
                    reauthProofCookies.issue(outcome.proof).toString(),
                )
                target.replaceQueryParam("reauth", "ok")
            }

            is IssueReauthProofService.Outcome.Rejected ->
                target.replaceQueryParam("reauth", "failed").replaceQueryParam("reason", outcome.reason)
        }
        redirectStrategy.sendRedirect(request, response, target.build().toUriString())
    }

    private companion object {
        const val REAUTH_NOT_SIGNED_IN = "not_signed_in"
    }
}
