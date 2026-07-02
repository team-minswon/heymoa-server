@file:Suppress("ktlint:standard:property-naming")

package com.realillust.acceptance

import com.realillust.analysis.domain.AnalysisStatus
import org.junit.jupiter.api.Test

class DeveloperApiAnalysisAcceptanceTest : AcceptanceSupport() {

    @Test
    fun `고객 개발자는 대시보드에서 발급한 API 키로 분석을 접수하고 대시보드에서 확인한다`() {
        val 사용자 = 온보딩이_완료된_대시보드_사용자를_준비한다(
            email = "acceptance-developer-api@example.com",
            organizationPublicId = "org_acceptance_developer_api",
        )
        val api_키 = api_키를_생성한다(
            accessToken = 사용자.accessToken,
            organizationPublicId = 사용자.organization.publicId,
            name = "Developer API acceptance key",
        )

        val 분석_id = 분석을_접수한다(api_키.secretKey)

        분석_상세에서_상태를_확인한다(api_키.secretKey, 분석_id, AnalysisStatus.RECEIVED)
        조직_분석_목록에서_분석을_확인한다(
            accessToken = 사용자.accessToken,
            organizationPublicId = 사용자.organization.publicId,
            analysisId = 분석_id,
            status = AnalysisStatus.RECEIVED,
        )
        현재_사용량을_조회해서_확인한다(
            accessToken = 사용자.accessToken,
            organizationPublicId = 사용자.organization.publicId,
            usedCount = 0,
            reservedCount = 1,
        )

        val 저장된_분석 = 저장된_분석을_조회한다(분석_id)
        분석_잡이_생성되었는지_확인한다(저장된_분석)
        분석_예약_사용량을_확인한다(저장된_분석, "RESERVED")
    }
}
