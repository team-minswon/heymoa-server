package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.auth.presentation.api.security.DesktopAuthCompletionPage
import com.heymoa.auth.presentation.api.security.DesktopBrowserAuthHandler
import com.heymoa.shared.infra.AuthProperties
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.security.core.AuthenticationException
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler
import org.springframework.stereotype.Component

@Component
class OAuth2AuthenticationFailureHandler(
    private val authProperties: AuthProperties,
    private val cookieAuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository,
    private val desktopBrowserAuthHandler: DesktopBrowserAuthHandler,
) : SimpleUrlAuthenticationFailureHandler() {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun onAuthenticationFailure(
        request: HttpServletRequest,
        response: HttpServletResponse,
        exception: AuthenticationException,
    ) {
        // 이 경로에는 사용자의 동의 취소와 공급자·설정 장애가 함께 들어옵니다. 스택과 예외
        // 메시지는 남기지 않습니다 — 토큰·사용자정보 요청 실패는 공급자 응답을 cause 와 메시지에
        // 안고 옵니다. 사용자 취소와 공급자 장애는 OAuth2 표준 오류 코드(access_denied,
        // temporarily_unavailable 등)와 cause 의 예외 이름으로 가릅니다.
        log.warn(
            "OAuth2 인증 실패: uri={}, exception={}, reason={}, causeException={}",
            request.requestURI,
            exception.javaClass.simpleName,
            (exception as? OAuth2AuthenticationException)?.error?.errorCode,
            exception.cause?.javaClass?.simpleName,
        )

        cookieAuthorizationRequestRepository.removeAuthorizationRequest(request, response)
        val ticket = desktopBrowserAuthHandler.ticket(request)
        if (ticket != null) {
            val target = desktopBrowserAuthHandler.failure(ticket)
            if (DesktopAuthCompletionPage.write(response, target.url, target.language)) return
            redirectStrategy.sendRedirect(request, response, target.url)
            return
        }
        redirectStrategy.sendRedirect(request, response, authProperties.google.failureRedirectUri)
    }
}
