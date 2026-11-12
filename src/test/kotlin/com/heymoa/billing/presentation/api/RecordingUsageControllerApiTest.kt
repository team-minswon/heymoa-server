package com.heymoa.billing.presentation.api

import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.user.application.UserRepository
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test

/**
 * 녹음 사용량 조회의 접근 규칙을 실제 보안 체인·서비스·DB 로 본다(V04 25번). 문서화 시험(`RecordingUsageControllerDocsTest`)은 서비스 대역이
 * 예외를 던지게 해 멤버 검사 줄을 지워도 통과하므로, 그 검사는 여기서 덮는다.
 */
class RecordingUsageControllerApiTest(private val scenario: BillingScenario, private val users: UserRepository) :
    AbstractApiTest() {
    @Test
    fun `사용량 조회는 비멤버 404 이고 멤버와 ADMIN 은 이번 달 Free 사용량을 본다`() {
        val team = scenario.team()
        val outsider = scenario.team().adminId

        authed(outsider).get(usage(team)).then().statusCode(404).body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
        listOf(team.memberId, team.adminId).forEach {
            authed(it).get(usage(team)).then().statusCode(200)
                .body("data.enforced", equalTo(true))
                .body("data.periodKind", equalTo("FREE"))
                .body("data.allowanceMinutes", equalTo(BillingProperties.Free().recordingAllowanceMinutes.toInt()))
        }
    }

    private fun authed(userId: String) =
        given().cookie(cookieName(), accessToken(requireNotNull(users.findById(userId))))

    private fun usage(team: BillingScenario.Team) = "/v1/workspaces/${team.workspaceId}/billing/usage"
}
