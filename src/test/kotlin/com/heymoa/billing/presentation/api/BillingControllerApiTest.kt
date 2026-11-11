package com.heymoa.billing.presentation.api

import com.heymoa.support.AbstractApiTest
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test

/** 요금제 조회·등록 열기의 접근 규칙을 실제 보안 체인과 DB 로 본다. 업무 분기는 `*ServiceIT`, 계약은 DocsTest 가 본다. */
class BillingControllerApiTest(private val fixtures: Fixtures, private val enforced: EnforcedBillingWorkspaces) :
    AbstractApiTest() {
    @Test
    fun `멤버가 아닌 공간의 요금제는 404 이고 멤버는 청구 상세 없이 본다`() {
        val workspace = enforcedWorkspace()
        val member = member(workspace, WorkspaceMemberRole.MEMBER)

        authed(fixtures.user()).get(billing(workspace)).then().statusCode(404)
        authed(member).get(billing(workspace)).then().statusCode(200)
            .body("data.enforced", equalTo(true))
            .body("data.status", equalTo("FREE"))
            .body("data.entitlement.planCode", equalTo("FREE"))
            .body("data.product.planCode", equalTo("PRO"))
            .body("data.product.recordingAllowanceMinutes", nullValue())
            .body("data.product.freeRecordingAllowanceMinutes", equalTo(1800))
            .body("data.detail", nullValue())
    }

    @Test
    fun `ADMIN 이 아니면 카드 등록을 열 수 없고 집행 대상이 아닌 공간은 조회만 enforced=false 다`() {
        val workspace = enforcedWorkspace()
        authed(member(workspace, WorkspaceMemberRole.MEMBER)).body(purchase()).post(setups(workspace))
            .then().statusCode(403).body("error.code", equalTo("WORKSPACE_ACCESS_DENIED"))

        val plain = fixtures.workspace()
        val admin = member(plain, WorkspaceMemberRole.ADMIN)
        authed(admin).get(billing(plain)).then().statusCode(200).body("data.enforced", equalTo(false))
        authed(admin).body(purchase()).post(setups(plain))
            .then().statusCode(403).body("error.code", equalTo("BILLING_NOT_AVAILABLE"))
    }

    @Test
    fun `로그인 없이는 결제 API 를 부를 수 없다 — callback 두 경로만 공개다`() {
        val workspace = enforcedWorkspace()

        given().get(billing(workspace)).then().statusCode(401)
        given().get("/v1/billing/returns/other").then().statusCode(401)
    }

    private fun enforcedWorkspace(): Workspace = fixtures.workspace().also { enforced.enforce(requireNotNull(it.id)) }

    private fun member(workspace: Workspace, role: WorkspaceMemberRole): User =
        fixtures.user().also { fixtures.member(workspace, it, role) }

    private fun authed(user: User) = given().cookie(cookieName(), accessToken(user))

    private fun billing(workspace: Workspace) = "/v1/workspaces/${workspace.id}/billing"

    private fun setups(workspace: Workspace) = "/v1/workspaces/${workspace.id}/billing/setups"

    private fun purchase() = mapOf(
        "purpose" to "PURCHASE",
        "expectedProductVersion" to "TEST_MONTHLY_V1",
        "agreementVersion" to "BILLING_TEST_V1",
        "requestKey" to "rk-1",
    )
}
