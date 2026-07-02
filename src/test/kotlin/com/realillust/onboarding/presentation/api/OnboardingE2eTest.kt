package com.realillust.onboarding.presentation.api

import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.TokenProvider
import com.realillust.support.AbstractE2eTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import io.restassured.RestAssured
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus

class OnboardingE2eTest(
    private val userRepository: UserRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {

    @Test
    fun `온보딩 프로필을 제출하고 완료 상태를 조회한다`() {
        val user = userRepository.save(
            User(name = "Onboarding User", email = "onboarding@example.com", emailVerified = true, image = null),
        )
        val accessToken = tokenProvider.issueAccessToken(user.id).token

        RestAssured.given()
            .contentType("application/json")
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .body(
                """
                {
                  "acquisitionSource": "검색",
                  "userType": "개발자",
                  "primaryUseCase": "API 연동"
                }
                """.trimIndent(),
            )
            .post("/v1/onboarding/profile")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data.onboardingCompleted", equalTo(true))

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/users/me")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data.onboardingCompleted", equalTo(true))
    }

    @Test
    fun `빈 답변은 거절한다`() {
        val user = userRepository.save(
            User(name = "Invalid User", email = "invalid-onboarding@example.com", emailVerified = true, image = null),
        )
        val accessToken = tokenProvider.issueAccessToken(user.id).token

        RestAssured.given()
            .contentType("application/json")
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .body(
                """
                {
                  "acquisitionSource": "   ",
                  "userType": "개발자",
                  "primaryUseCase": "API 연동"
                }
                """.trimIndent(),
            )
            .post("/v1/onboarding/profile")
            .then()
            .statusCode(HttpStatus.BAD_REQUEST.value())
    }

    @Test
    fun `이미 완료한 사용자의 재제출은 거절한다`() {
        val user = userRepository.save(
            User(
                name = "Duplicate User",
                email = "duplicate-onboarding@example.com",
                emailVerified = true,
                image = null,
            ),
        )
        val accessToken = tokenProvider.issueAccessToken(user.id).token
        val body = """
            {
              "acquisitionSource": "검색",
              "userType": "개발자",
              "primaryUseCase": "API 연동"
            }
        """.trimIndent()

        RestAssured.given()
            .contentType("application/json")
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .body(body)
            .post("/v1/onboarding/profile")
            .then()
            .statusCode(HttpStatus.OK.value())

        RestAssured.given()
            .contentType("application/json")
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .body(body)
            .post("/v1/onboarding/profile")
            .then()
            .statusCode(HttpStatus.CONFLICT.value())
            .body("error.code", equalTo("ONBOARDING_ALREADY_COMPLETED"))
    }
}
