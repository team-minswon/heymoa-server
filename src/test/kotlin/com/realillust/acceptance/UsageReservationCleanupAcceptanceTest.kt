package com.realillust.acceptance

import com.realillust.analysis.application.AnalysisUsageHandler
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

class UsageReservationCleanupAcceptanceTest : AcceptanceSupport() {

    @Autowired
    private lateinit var analysisUsageHandler: AnalysisUsageHandler

    @Test
    fun `사용량 정리 handler는 오래된 예약을 만료시키고 예약 카운터를 보정한다`() {
        val dashboardUser = prepareOnboardingCompletedDashboardUser(
            email = "acceptance-usage-cleanup@example.com",
            organizationPublicId = "org_acceptance_usage_cleanup",
        )
        val apiKey = api_키를_생성한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            name = "Usage cleanup acceptance key",
        )
        val analysisId = 분석을_접수한다(apiKey.secretKey)
        val receivedAnalysis = findSavedAnalysis(analysisId)
        markUsageReservationExpired(receivedAnalysis)
        현재_사용량을_조회해서_확인한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            usedCount = 0,
            reservedCount = 1,
        )

        val expiredCount = analysisUsageHandler.expireStaleReservations(10)

        assertThat(expiredCount).isEqualTo(1)
        현재_사용량을_조회해서_확인한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            usedCount = 0,
            reservedCount = 0,
        )
        assertUsageReservationStatus(receivedAnalysis, "EXPIRED")
    }
}
