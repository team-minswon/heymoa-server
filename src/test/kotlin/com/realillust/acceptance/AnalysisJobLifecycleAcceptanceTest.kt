@file:Suppress("ktlint:standard:property-naming")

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
        val 사용자 = 온보딩이_완료된_대시보드_사용자를_준비한다(
            email = "acceptance-analysis-job@example.com",
            organizationPublicId = "org_acceptance_analysis_job",
        )
        val api_키 = api_키를_생성한다(
            accessToken = 사용자.accessToken,
            organizationPublicId = 사용자.organization.publicId,
            name = "Analysis job acceptance key",
        )
        웹훅_엔드포인트를_등록한다(사용자.accessToken, 사용자.organization.publicId)
        every { imageAnalysisWorkerClient.analyze(any()) } returns ImageAnalysisWorkerResponse()

        val 분석_id = 분석을_접수한다(api_키.secretKey)
        val 접수된_분석 = 저장된_분석을_조회한다(분석_id)
        val 접수_사용량 = 사용량_기간을_조회한다(사용자.organization.id)
        assertThat(접수_사용량.usedCount).isEqualTo(0)
        assertThat(접수_사용량.reservedCount).isEqualTo(1)

        val 처리된_잡_개수 = analysisJobHandler.processDueJobs(10)

        assertThat(처리된_잡_개수).isEqualTo(1)
        분석_상세에서_상태를_확인한다(api_키.secretKey, 분석_id, AnalysisStatus.SUCCEEDED)
        조직_분석_목록에서_분석을_확인한다(
            accessToken = 사용자.accessToken,
            organizationPublicId = 사용자.organization.publicId,
            analysisId = 분석_id,
            status = AnalysisStatus.SUCCEEDED,
        )
        현재_사용량을_조회해서_확인한다(
            accessToken = 사용자.accessToken,
            organizationPublicId = 사용자.organization.publicId,
            usedCount = 1,
            reservedCount = 0,
        )

        val 처리_사용량 = 사용량_기간을_조회한다(사용자.organization.id)
        assertThat(처리_사용량.usedCount).isEqualTo(1)
        assertThat(처리_사용량.reservedCount).isEqualTo(0)
        분석_예약_사용량을_확인한다(접수된_분석, "COMMITTED")
        웹훅_발송이_생성되었는지_확인한다(접수된_분석)
    }
}
