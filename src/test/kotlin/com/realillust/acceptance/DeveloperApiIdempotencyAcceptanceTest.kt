package com.realillust.acceptance

import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus

class DeveloperApiIdempotencyAcceptanceTest : AcceptanceSupport() {

    @Test
    fun `고객 개발자는 같은 멱등성 키로 재시도하면 같은 분석 접수 응답을 받는다`() {
        val dashboardUser = prepareOnboardingCompletedDashboardUser(
            email = "acceptance-idempotency-replay@example.com",
            organizationPublicId = "org_acc_idem_replay",
        )
        val apiKey = api_키를_생성한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            name = "Idempotency replay acceptance key",
        )
        val payload = """{"input":{"kind":"untyped","value":"same-request"}}"""
        val idempotencyKey = "acceptance-idempotency-replay-key"

        val firstAnalysisId = 분석을_접수한다(
            secretKey = apiKey.secretKey,
            payload = payload,
            idempotencyKey = idempotencyKey,
        )
        val secondAnalysisId = 분석을_접수한다(
            secretKey = apiKey.secretKey,
            payload = payload,
            idempotencyKey = idempotencyKey,
        )

        assertThat(secondAnalysisId).isEqualTo(firstAnalysisId)
        현재_사용량을_조회해서_확인한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            usedCount = 0,
            reservedCount = 1,
        )
        assertThat(
            findSavedIdempotencyKey(
                organizationId = dashboardUser.organization.id,
                apiKeyId = apiKey.databaseId,
                idempotencyKey = idempotencyKey,
            )?.responseStatusCode,
        ).isEqualTo(HttpStatus.ACCEPTED.value())
    }

    @Test
    fun `고객 개발자는 같은 멱등성 키로 다른 본문을 보내면 충돌 응답을 받는다`() {
        val dashboardUser = prepareOnboardingCompletedDashboardUser(
            email = "acceptance-idempotency-conflict@example.com",
            organizationPublicId = "org_acc_idem_conflict",
        )
        val apiKey = api_키를_생성한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            name = "Idempotency conflict acceptance key",
        )
        val idempotencyKey = "acceptance-idempotency-conflict-key"

        분석을_접수한다(
            secretKey = apiKey.secretKey,
            payload = """{"input":{"kind":"untyped","value":"first"}}""",
            idempotencyKey = idempotencyKey,
        )

        분석_접수_요청을_보낸다(
            secretKey = apiKey.secretKey,
            payload = """{"input":{"kind":"untyped","value":"second"}}""",
            idempotencyKey = idempotencyKey,
        )
            .then()
            .statusCode(HttpStatus.CONFLICT.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("IDEMPOTENCY_CONFLICT"))

        현재_사용량을_조회해서_확인한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            usedCount = 0,
            reservedCount = 1,
        )
    }
}
