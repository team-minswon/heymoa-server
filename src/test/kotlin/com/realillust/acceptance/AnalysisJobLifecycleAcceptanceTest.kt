package com.realillust.acceptance

import com.ninjasquad.springmockk.MockkBean
import com.realillust.analysis.application.AnalysisJobHandler
import com.realillust.analysis.application.ImageAnalysisWorkerClient
import com.realillust.analysis.application.dto.ImageAnalysisWorkerResponse
import com.realillust.analysis.domain.AnalysisStatus
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

class AnalysisJobLifecycleAcceptanceTest : AcceptanceSupport() {

    @Autowired
    private lateinit var analysisJobHandler: AnalysisJobHandler

    @MockkBean
    private lateinit var imageAnalysisWorkerClient: ImageAnalysisWorkerClient

    @Test
    fun `저장된 분석 job은 handler tick에서 worker 성공 후 사용량과 웹훅 발송을 반영한다`() {
        val dashboardUser = prepareOnboardingCompletedDashboardUser(
            email = "acceptance-analysis-job@example.com",
            organizationPublicId = "org_acceptance_analysis_job",
        )
        val apiKey = api_키를_생성한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            name = "Analysis job acceptance key",
        )
        웹훅_엔드포인트를_등록한다(dashboardUser.accessToken, dashboardUser.organization.publicId)
        every { imageAnalysisWorkerClient.analyze(any()) } returns ImageAnalysisWorkerResponse()

        val analysisId = 분석을_접수한다(apiKey.secretKey)
        val receivedAnalysis = findSavedAnalysis(analysisId)
        val receivedUsagePeriod = findCurrentUsagePeriod(dashboardUser.organization.id)
        assertThat(receivedUsagePeriod.usedCount).isEqualTo(0)
        assertThat(receivedUsagePeriod.reservedCount).isEqualTo(1)

        val processedJobCount = analysisJobHandler.processDueJobs(10)

        assertThat(processedJobCount).isEqualTo(1)
        분석_상세에서_상태를_확인한다(apiKey.secretKey, analysisId, AnalysisStatus.SUCCEEDED)
        조직_분석_목록에서_분석을_확인한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            analysisId = analysisId,
            status = AnalysisStatus.SUCCEEDED,
        )
        현재_사용량을_조회해서_확인한다(
            accessToken = dashboardUser.accessToken,
            organizationPublicId = dashboardUser.organization.publicId,
            usedCount = 1,
            reservedCount = 0,
        )

        val processedUsagePeriod = findCurrentUsagePeriod(dashboardUser.organization.id)
        assertThat(processedUsagePeriod.usedCount).isEqualTo(1)
        assertThat(processedUsagePeriod.reservedCount).isEqualTo(0)
        assertUsageReservationStatus(receivedAnalysis, "COMMITTED")
        assertWebhookDeliveryCreated(receivedAnalysis)
    }
}
