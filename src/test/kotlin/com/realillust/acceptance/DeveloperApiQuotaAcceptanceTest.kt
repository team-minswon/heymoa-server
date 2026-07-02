package com.realillust.acceptance

import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus

class DeveloperApiQuotaAcceptanceTest : AcceptanceSupport() {

    @Test
    fun `고객 개발자는 월간 사용량 한도에 도달하면 분석 접수가 차단된다`() {
        val dashboardUser = prepareOnboardingCompletedDashboardUser(
            email = "acceptance-quota@example.com",
            organizationPublicId = "org_acceptance_quota",
        )
        val apiKey = api_키를_생성한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            name = "Quota acceptance key",
        )
        setCurrentUsagePeriodCounts(
            organizationId = dashboardUser.organization.id,
            usedCount = 100,
            reservedCount = 0,
        )

        분석_접수_요청을_보낸다(
            secretKey = apiKey.secretKey,
            payload = """{"input":{"kind":"untyped","value":"quota-blocked"}}""",
        )
            .then()
            .statusCode(HttpStatus.PAYMENT_REQUIRED.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("QUOTA_EXCEEDED"))

        현재_사용량을_조회해서_확인한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            usedCount = 100,
            reservedCount = 0,
        )
    }
}
