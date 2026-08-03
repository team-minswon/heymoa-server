package com.heymoa.support.acceptance

import com.heymoa.auth.application.TokenProvider
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.user.domain.User
import io.restassured.RestAssured.given
import io.restassured.specification.RequestSpecification
import org.springframework.stereotype.Component

/**
 * 인수 테스트의 인증. 기반 클래스와 각 `*Steps` 컴포넌트가 함께 쓴다.
 *
 * API 쪽은 `AbstractApiTest`의 `accessToken(user)`·`cookieName()`을 쓴다. 여기가 따로 있는 것은
 * 인수 테스트가 기반 클래스가 아니라 `*Steps` 컴포넌트에서도 인증된 요청을 시작하기 때문이다 —
 * 컴포넌트는 테스트 기반 클래스를 상속하지 않으므로 주입받을 대상이 필요하다.
 */
@Component
class AcceptanceAuth(private val tokenProvider: TokenProvider, private val authProperties: AuthProperties) {
    /** 이 사용자로 인증된 요청을 시작한다. */
    fun 로그인한(사용자: User): RequestSpecification = given().cookie(
        authProperties.accessToken.cookie.name,
        tokenProvider.issueAccessToken(requireNotNull(사용자.id)),
    )

    /**
     * WebSocket handshake에 실을 `이름=값` 쿠키.
     *
     * STOMP 연결은 RestAssured를 타지 않아 [로그인한]을 쓸 수 없다 — handshake HTTP 헤더에
     * 직접 넣어야 한다.
     */
    fun 인증쿠키(사용자: User): String =
        "${authProperties.accessToken.cookie.name}=${tokenProvider.issueAccessToken(requireNotNull(사용자.id))}"
}
