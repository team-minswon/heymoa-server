package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.RunBillingTickService
import com.heymoa.billing.application.SetupRepository
import com.heymoa.billing.application.SubscriptionRepository
import com.heymoa.billing.application.invoke
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test

/** 요금제 조회·등록 열기의 접근 규칙을 실제 보안 체인과 DB 로 본다. 업무 분기는 `*ServiceIT`, 계약은 DocsTest 가 본다. */
class BillingControllerApiTest(
    private val fixtures: Fixtures,
    private val enforced: EnforcedBillingWorkspaces,
    private val scenario: BillingScenario,
    private val setups: SetupRepository,
    private val users: UserRepository,
    private val workspaces: WorkspaceRepository,
    private val subscriptions: SubscriptionRepository,
    private val runBillingTickService: RunBillingTickService,
) : AbstractApiTest() {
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
            .body(
                "data.product.freeRecordingAllowanceMinutes",
                equalTo(BillingProperties.Free().recordingAllowanceMinutes.toInt()),
            )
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
    fun `로그인 없이는 결제 API 를 부를 수 없다`() {
        val workspace = enforcedWorkspace()

        given().get(billing(workspace)).then().statusCode(401)
        given().post("/v1/workspaces/${workspace.id}/billing/setups/0HZX2K7M9Q4AD/card").then().statusCode(401)
    }

    /** 같은 사람이 두 공간의 ADMIN 이어도 경로의 공간이 아닌 등록은 없는 등록이다(root 일치). 그 등록은 그대로다. */
    @Test
    fun `다른 공간의 등록은 그 공간의 ADMIN 이 연 것이어도 이 공간 경로로 카드 제출·취소할 수 없다`() {
        val here = scenario.team()
        scenario.create(here)
        val there = scenario.team()
        fixtures.member(
            requireNotNull(workspaces.findById(there.workspaceId)),
            requireNotNull(users.findById(here.adminId)),
            WorkspaceMemberRole.ADMIN,
        )
        val theirs = scenario.create(there, userId = here.adminId)

        assertSetupNotFound(here, here.adminId, theirs.setupId)
        assertThat(requireNotNull(setups.findById(theirs.setupId)).status).isEqualTo(SetupStatus.CREATED)
    }

    @Test
    fun `같은 공간의 다른 ADMIN 이 연 등록에는 카드를 제출하거나 취소할 수 없다`() {
        val team = scenario.team(admins = 2)
        val theirs = scenario.create(team, userId = team.adminIds[1])

        assertSetupNotFound(team, team.adminId, theirs.setupId)
        assertThat(requireNotNull(setups.findById(theirs.setupId)).status).isEqualTo(SetupStatus.CREATED)
    }

    /**
     * V04 25번 역할 행렬. 구매 시작(`purpose=PURCHASE`)과 카드 변경(`purpose=REPLACE`)을 역할마다 실제 보안 체인과 DB 로 연다. 비멤버 404·멤버
     * 403 이고 등록이 생기지 않는다. 유료 구독에서 ADMIN 의 카드 변경은 열리고 구매 시작은 업무 판정(이미 유료)에서 막힌다.
     */
    @Test
    fun `구매 시작과 카드 변경은 비멤버 404, 멤버 403 이고 ADMIN 만 업무 판정까지 간다`() {
        val team = scenario.team(admins = 2)
        scenario.completed(team)
        runBillingTickService()
        val outsider = requireNotNull(users.findById(scenario.team().adminId))
        val member = requireNotNull(users.findById(team.memberId))
        val workspaceId = team.workspaceId

        listOf("PURCHASE", "REPLACE").forEach { purpose ->
            authed(outsider).body(setup(purpose, "rk-out-$purpose")).post(setups(workspaceId))
                .then().statusCode(404).body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
            authed(member).body(setup(purpose, "rk-member-$purpose")).post(setups(workspaceId))
                .then().statusCode(403).body("error.code", equalTo("WORKSPACE_ACCESS_DENIED"))
        }
        assertThat(setups.findInProgressBySubscriptionId(subscriptionIdOf(workspaceId))).isNull()

        val admin = requireNotNull(users.findById(team.adminIds[1]))
        authed(admin).body(setup("PURCHASE", "rk-admin-purchase")).post(setups(workspaceId))
            .then().statusCode(409)
        authed(admin).body(setup("REPLACE", "rk-admin-replace")).post(setups(workspaceId))
            .then().statusCode(201)
        assertThat(setups.findInProgressBySubscriptionId(subscriptionIdOf(workspaceId))?.purpose)
            .isEqualTo(SetupPurpose.REPLACE)
    }

    /** 시도 상한(사용자 10분 5회)은 PG 발급까지 간 제출만 센다. 모양 검사에서 끝난 400 은 몇 번이어도 다음 제출을 막지 않는다. */
    @Test
    fun `입력 오류 400 으로 끝난 카드 제출은 시도 상한에 세지 않는다`() {
        val team = scenario.team()
        val created = scenario.create(team)
        val admin = requireNotNull(users.findById(team.adminId))
        val path = "/v1/workspaces/${team.workspaceId}/billing/setups/${created.setupId}/card"
        val wrongChecksum = card() + ("cardNumber" to BillingScenario.CARD_NUMBER.dropLast(1) + "2")

        repeat(6) { authed(admin).body(wrongChecksum).post(path).then().statusCode(400) }

        authed(admin).body(card()).post(path).then().statusCode(200).body("data.setupStatus", equalTo("ISSUED"))
    }

    private fun subscriptionIdOf(workspaceId: String): String =
        requireNotNull(requireNotNull(subscriptions.findByWorkspaceId(workspaceId)).id)

    private fun setups(workspaceId: String) = "/v1/workspaces/$workspaceId/billing/setups"

    private fun setup(purpose: String, requestKey: String) =
        purchase() + mapOf("purpose" to purpose, "requestKey" to requestKey)

    private fun assertSetupNotFound(team: BillingScenario.Team, userId: String, setupId: String) {
        val user = requireNotNull(users.findById(userId))
        authed(user).body(card())
            .post("/v1/workspaces/${team.workspaceId}/billing/setups/$setupId/card")
            .then().statusCode(404).body("error.code", equalTo("BILLING_SETUP_NOT_FOUND"))
        authed(user).post("/v1/workspaces/${team.workspaceId}/billing/setups/$setupId/cancel")
            .then().statusCode(404).body("error.code", equalTo("BILLING_SETUP_NOT_FOUND"))
    }

    private fun enforcedWorkspace(): Workspace = fixtures.workspace().also { enforced.enforce(requireNotNull(it.id)) }

    private fun member(workspace: Workspace, role: WorkspaceMemberRole): User =
        fixtures.user().also { fixtures.member(workspace, it, role) }

    private fun authed(user: User) = given().cookie(cookieName(), accessToken(user))

    private fun billing(workspace: Workspace) = "/v1/workspaces/${workspace.id}/billing"

    private fun setups(workspace: Workspace) = "/v1/workspaces/${workspace.id}/billing/setups"

    private fun card() = mapOf(
        "cardNumber" to BillingScenario.CARD_NUMBER,
        "expiryMonth" to "12",
        "expiryYear" to "30",
        "identity" to "800101",
        "passwordPrefix" to "12",
    )

    private fun purchase() = mapOf(
        "purpose" to "PURCHASE",
        "expectedProductVersion" to "TEST_MONTHLY_V1",
        "agreementVersion" to "BILLING_TEST_V1",
        "requestKey" to "rk-1",
    )
}
