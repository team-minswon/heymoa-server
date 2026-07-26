package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.common.presentation.api.security.AuthProperties
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler
import org.springframework.stereotype.Component

@Component
class OAuth2AuthenticationFailureHandler(
    private val authProperties: AuthProperties,
    private val cookieAuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository,
) : SimpleUrlAuthenticationFailureHandler() {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun onAuthenticationFailure(
        request: HttpServletRequest,
        response: HttpServletResponse,
        exception: AuthenticationException,
    ) {
        // 이 경로에는 사용자의 동의 취소와 공급자·설정 장애가 함께 들어옵니다. 앞은 예상된
        // 흐름이라 예외 이름과 요청 경로면 충분하고, 뒤는 원인 예외가 유일한 단서입니다.
        // cause 유무로 가릅니다 — 동의 취소는 cause 없이 오고, 토큰·사용자정보 요청 실패는
        // 원인을 안고 옵니다.
        if (exception.cause != null) {
            log.warn(
                "OAuth2 인증 실패: uri={}, exception={}",
                request.requestURI,
                exception.javaClass.simpleName,
                exception,
            )
        } else {
            // 스택은 생략하되 메시지는 남깁니다. 공급자가 access_denied·temporarily_unavailable
            // 같은 오류를 cause 없이 돌려주므로, 메시지가 없으면 사용자 취소와 공급자 장애를
            // 구분할 수 없습니다.
            log.warn(
                "OAuth2 인증 실패: uri={}, exception={}, reason={}",
                request.requestURI,
                exception.javaClass.simpleName,
                exception.message,
            )
        }

        cookieAuthorizationRequestRepository.removeAuthorizationRequest(request, response)
        redirectStrategy.sendRedirect(request, response, authProperties.google.failureRedirectUri)
    }
}
