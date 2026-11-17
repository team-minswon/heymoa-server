package com.heymoa.support.acceptance

import com.heymoa.auth.application.TokenProvider
import com.heymoa.shared.infra.AuthProperties
import com.heymoa.user.domain.User
import io.restassured.RestAssured.given
import io.restassured.specification.RequestSpecification
import org.springframework.stereotype.Component

@Component
class AcceptanceAuth(private val tokenProvider: TokenProvider, private val authProperties: AuthProperties) {
    fun 로그인한(사용자: User): RequestSpecification = given().cookie(
        authProperties.accessToken.cookie.name,
        tokenProvider.issueAccessToken(requireNotNull(사용자.id)),
    )

    fun 인증쿠키(사용자: User): String =
        "${authProperties.accessToken.cookie.name}=${tokenProvider.issueAccessToken(requireNotNull(사용자.id))}"
}
