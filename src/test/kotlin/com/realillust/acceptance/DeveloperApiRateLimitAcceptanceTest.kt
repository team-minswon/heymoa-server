package com.realillust.acceptance

import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.HttpStatus

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "analysis.rate-limit.per-second-limit=2",
        "analysis.rate-limit.ten-minute-limit=100000",
    ],
)
class DeveloperApiRateLimitAcceptanceTest : AcceptanceSupport() {

    @Test
    @Disabled("Caffeine Cache 에 대해서 Context 공유로 실패할 수 있음 / 추후 처리 필요")
    fun `고객 개발자는 초당 요청 한도를 넘기면 rate limit 응답을 받는다`() {
        val dashboardUser = prepareOnboardingCompletedDashboardUser(
            email = "acceptance-rate-limit@example.com",
            organizationPublicId = "org_acceptance_rate_limit",
        )
        val apiKey = api_키를_생성한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            name = "Rate limit acceptance key",
        )

        분석을_접수한다(apiKey.secretKey, """{"input":{"kind":"untyped","value":"rate-1"}}""")
        분석을_접수한다(apiKey.secretKey, """{"input":{"kind":"untyped","value":"rate-2"}}""")

        분석_접수_요청을_보낸다(
            secretKey = apiKey.secretKey,
            payload = """{"input":{"kind":"untyped","value":"rate-3"}}""",
        )
            .then()
            .statusCode(HttpStatus.TOO_MANY_REQUESTS.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("RATE_LIMIT_EXCEEDED"))
    }
}
