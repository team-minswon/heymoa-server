package com.realillust.onboarding.presentation

import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.TokenProvider
import com.realillust.common.presentation.response.AppResponse
import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.domain.OnboardingProfile
import com.realillust.support.AbstractE2eTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import io.restassured.RestAssured
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.http.HttpStatus
import org.springframework.context.annotation.Import
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

@Import(OnboardingRequiredInterceptorTest.TestControllerConfiguration::class)
class OnboardingRequiredInterceptorTest(
    private val userRepository: UserRepository,
    private val onboardingProfileRepository: OnboardingProfileRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {

    @Test
    fun `온보딩 미완료 사용자는 앱 기능 API를 사용할 수 없다`() {
        val user = userRepository.save(
            User(name = "Locked User", email = "locked@example.com", emailVerified = true, image = null),
        )
        val accessToken = tokenProvider.issueAccessToken(user.id).token

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/test-app-feature")
            .then()
            .statusCode(HttpStatus.FORBIDDEN.value())
            .body("error.code", equalTo("ONBOARDING_REQUIRED"))
    }

    @Test
    fun `온보딩 완료 사용자는 앱 기능 API를 사용할 수 있다`() {
        val user = userRepository.save(
            User(name = "Unlocked User", email = "unlocked@example.com", emailVerified = true, image = null),
        )
        onboardingProfileRepository.save(
            OnboardingProfile(
                userId = user.id,
                acquisitionSource = "검색",
                userType = "개발자",
                primaryUseCase = "API 연동",
                completedAt = Instant.now(),
            ),
        )
        val accessToken = tokenProvider.issueAccessToken(user.id).token

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/test-app-feature")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data", equalTo("ok"))
    }

    @TestConfiguration
    class TestControllerConfiguration {
        @Bean
        fun testAppFeatureController(): TestAppFeatureController = TestAppFeatureController()
    }

    @RestController
    @RequestMapping("/v1/test-app-feature")
    class TestAppFeatureController {
        @GetMapping
        fun get(): AppResponse<String> = AppResponse.success("ok")
    }
}
