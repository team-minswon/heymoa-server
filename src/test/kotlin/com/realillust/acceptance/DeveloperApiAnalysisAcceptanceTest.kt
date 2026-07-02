package com.realillust.acceptance

import com.realillust.analysis.domain.AnalysisStatus
import org.junit.jupiter.api.Test

class DeveloperApiAnalysisAcceptanceTest : AcceptanceSupport() {

    @Test
    fun `고객 개발자는 대시보드에서 발급한 API 키로 분석을 접수하고 대시보드에서 확인한다`() {
        val dashboardUser = prepareOnboardingCompletedDashboardUser(
            email = "acceptance-developer-api@example.com",
            organizationPublicId = "org_acceptance_developer_api",
        )
        val apiKey = api_키를_생성한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            name = "Developer API acceptance key",
        )

        val analysisId = 분석을_접수한다(apiKey.secretKey)

        분석_상세에서_상태를_확인한다(apiKey.secretKey, analysisId, AnalysisStatus.RECEIVED)
        조직_분석_목록에서_분석을_확인한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            analysisId = analysisId,
            status = AnalysisStatus.RECEIVED,
        )
        현재_사용량을_조회해서_확인한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            usedCount = 0,
            reservedCount = 1,
        )

        val savedAnalysis = findSavedAnalysis(analysisId)
        assertAnalysisJobCreated(savedAnalysis)
        assertUsageReservationStatus(savedAnalysis, "RESERVED")
    }
}
