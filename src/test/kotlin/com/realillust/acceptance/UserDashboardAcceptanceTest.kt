@file:Suppress("ktlint:standard:property-naming")

package com.realillust.acceptance

import org.junit.jupiter.api.Test

class UserDashboardAcceptanceTest : AcceptanceSupport() {

    @Test
    fun `대시보드 사용자는 온보딩 후 개발자 설정과 사용량을 확인한다`() {
        val 사용자 = 온보딩이_필요한_대시보드_사용자를_준비한다(
            email = "acceptance-dashboard@example.com",
            organizationPublicId = "org_acceptance_dashboard",
        )

        온보딩_프로필을_제출한다(사용자.accessToken)
        내_정보에서_온보딩_완료를_확인한다(사용자.accessToken)
        내_조직_목록을_조회해서_확인한다(사용자.accessToken, 사용자.organization.publicId)

        val api_키 = api_키를_생성한다(
            accessToken = 사용자.accessToken,
            organizationPublicId = 사용자.organization.publicId,
            name = "Dashboard acceptance key",
        )
        api_키_목록에서_생성된_키를_확인한다(
            accessToken = 사용자.accessToken,
            organizationPublicId = 사용자.organization.publicId,
            createdApiKey = api_키,
        )

        val 웹훅_id = 웹훅_엔드포인트를_등록한다(사용자.accessToken, 사용자.organization.publicId)
        웹훅_엔드포인트_목록에서_등록된_엔드포인트를_확인한다(
            accessToken = 사용자.accessToken,
            organizationPublicId = 사용자.organization.publicId,
            webhookId = 웹훅_id,
        )
        현재_사용량을_조회해서_확인한다(
            accessToken = 사용자.accessToken,
            organizationPublicId = 사용자.organization.publicId,
            usedCount = 0,
            reservedCount = 0,
        )
    }
}
