package com.realillust.onboarding.presentation

import com.realillust.common.presentation.api.security.UserPrincipal
import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.application.exception.OnboardingRequiredException
import com.realillust.onboarding.presentation.api.OnboardingRequiredInterceptor
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder

class OnboardingRequiredInterceptorTest :
    DescribeSpec({
        afterTest {
            SecurityContextHolder.clearContext()
        }

        describe("온보딩 필수 인터셉터") {
            it("버전 1 API 밖의 요청은 온보딩 여부를 조회하지 않는다") {
                val fixture = interceptorFixture()

                val allowed = fixture.interceptor.preHandle(
                    request(method = "GET", uri = "/actuator/health"),
                    MockHttpServletResponse(),
                    handler(),
                )

                allowed.shouldBeTrue()
                verify(exactly = 0) {
                    fixture.onboardingProfileRepository.existsCompletedByUserId(any())
                }
            }

            it("온보딩 전 허용 API는 온보딩 여부를 조회하지 않는다") {
                val fixture = interceptorFixture()
                authenticate(userId = 10L)
                val requests = listOf(
                    request(method = "POST", uri = "/v1/auth/logout"),
                    request(method = "GET", uri = "/v1/users/me"),
                    request(method = "POST", uri = "/v1/onboarding/profile"),
                )

                requests.forEach { request ->
                    fixture.interceptor.preHandle(request, MockHttpServletResponse(), handler()).shouldBeTrue()
                }
                verify(exactly = 0) {
                    fixture.onboardingProfileRepository.existsCompletedByUserId(any())
                }
            }

            it("인증 principal이 없으면 security filter가 처리하도록 통과시킨다") {
                val fixture = interceptorFixture()

                val allowed = fixture.interceptor.preHandle(
                    request(method = "GET", uri = "/v1/organizations"),
                    MockHttpServletResponse(),
                    handler(),
                )

                allowed.shouldBeTrue()
                verify(exactly = 0) {
                    fixture.onboardingProfileRepository.existsCompletedByUserId(any())
                }
            }

            it("온보딩 미완료 사용자가 보호된 API에 접근하면 예외를 던진다") {
                val fixture = interceptorFixture()
                authenticate(userId = 10L)
                every { fixture.onboardingProfileRepository.existsCompletedByUserId(10L) } returns false

                shouldThrow<OnboardingRequiredException> {
                    fixture.interceptor.preHandle(
                        request(method = "GET", uri = "/v1/organizations"),
                        MockHttpServletResponse(),
                        handler(),
                    )
                }
            }

            it("온보딩 완료 사용자는 보호된 API를 통과한다") {
                val fixture = interceptorFixture()
                authenticate(userId = 10L)
                every { fixture.onboardingProfileRepository.existsCompletedByUserId(10L) } returns true

                val allowed = fixture.interceptor.preHandle(
                    request(method = "GET", uri = "/v1/organizations"),
                    MockHttpServletResponse(),
                    handler(),
                )

                allowed.shouldBeTrue()
            }
        }
    })

private data class OnboardingRequiredInterceptorFixture(
    val onboardingProfileRepository: OnboardingProfileRepository,
    val interceptor: OnboardingRequiredInterceptor,
)

private fun interceptorFixture(): OnboardingRequiredInterceptorFixture {
    val repository = mockk<OnboardingProfileRepository>()
    return OnboardingRequiredInterceptorFixture(
        onboardingProfileRepository = repository,
        interceptor = OnboardingRequiredInterceptor(repository),
    )
}

private fun authenticate(userId: Long) {
    SecurityContextHolder.getContext().authentication = UsernamePasswordAuthenticationToken(
        UserPrincipal(userId),
        null,
        emptyList(),
    )
}

private fun request(method: String, uri: String): MockHttpServletRequest = MockHttpServletRequest(method, uri)

private fun handler(): Any = Any()
