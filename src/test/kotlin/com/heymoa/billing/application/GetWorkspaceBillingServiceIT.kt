package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.outbox.OutboxDrain
import com.heymoa.workspace.application.AcceptWorkspaceInvitationByTokenService
import com.heymoa.workspace.application.AcceptWorkspaceInvitationService
import com.heymoa.workspace.application.CreateWorkspaceInvitationService
import com.heymoa.workspace.application.CreateWorkspaceService
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class GetWorkspaceBillingServiceIT(
    private val getWorkspaceBillingService: GetWorkspaceBillingService,
    private val createWorkspaceService: CreateWorkspaceService,
    private val createWorkspaceInvitationService: CreateWorkspaceInvitationService,
    private val acceptWorkspaceInvitationService: AcceptWorkspaceInvitationService,
    private val acceptWorkspaceInvitationByTokenService: AcceptWorkspaceInvitationByTokenService,
    private val enforced: EnforcedBillingWorkspaces,
    private val fixtures: Fixtures,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val recordingSender: RecordingInvitationEmailSender,
    private val outboxDrain: OutboxDrain,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() {
        pg.reset()
        outboxDrain()
        recordingSender.reset()
    }

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `집행 대상이 아닌 공간은 enforced=false 만 준다`() {
        val team = scenario.team(enforce = false)

        val billing = getWorkspaceBillingService(team.workspaceId, team.adminId)

        assertThat(billing.enforced).isFalse()
        assertThat(billing.product).isNull()
        assertThat(billing.allowedActions).isEmpty()
    }

    @Test
    fun `root 가 없으면 FREE 로 답하고 조회가 root 를 만들지 않는다`() {
        val team = scenario.team()

        val admin = getWorkspaceBillingService(team.workspaceId, team.adminId)
        val member = getWorkspaceBillingService(team.workspaceId, team.memberId)

        assertThat(admin.status).isEqualTo(SubscriptionStatus.FREE)
        assertThat(admin.entitlement?.kind).isEqualTo(GrantSourceKind.FREE)
        assertThat(admin.allowedActions).containsExactly(BillingAction.START_PURCHASE)
        assertThat(member.allowedActions).isEmpty()
        assertThat(member.detail).isNull()
        assertThat(count("billing_subscriptions")).isZero()
    }

    @Test
    fun `남이 연 등록은 팀의 처리 중 사실만 보이고 등록 id 는 안 보인다`() {
        val team = scenario.team(admins = 2)
        val created = scenario.create(team, team.adminIds[0])

        val mine = getWorkspaceBillingService(team.workspaceId, team.adminIds[0])
        val other = getWorkspaceBillingService(team.workspaceId, team.adminIds[1])

        assertThat(mine.mySetupId).isEqualTo(created.setupId)
        assertThat(other.mySetupId).isNull()
        assertThat(other.teamSetupInProgress).isTrue()
        assertThat(other.allowedActions).containsExactly(BillingAction.REFRESH_STATUS)
    }

    @Test
    fun `워크스페이스 생성과 초대 수락 두 경로는 결제 행을 만들지 않는다`() {
        val owner = fixtures.user(email = "owner@heymoa.com")
        val workspaceId = createWorkspaceService(
            CreateWorkspaceCommand(requireNotNull(owner.id), "새팀", null),
        ).workspaceId
        enforced.enforce(workspaceId)
        val byId = fixtures.user(email = "by-id@heymoa.com")
        val byToken = fixtures.user(email = "by-token@heymoa.com")

        val first = invite(workspaceId, requireNotNull(owner.id), "by-id@heymoa.com")
        acceptWorkspaceInvitationService(first.first, requireNotNull(byId.id))
        val second = invite(workspaceId, requireNotNull(owner.id), "by-token@heymoa.com")
        acceptWorkspaceInvitationByTokenService(second.second, requireNotNull(byToken.id))

        listOf("billing_subscriptions", "billing_contracts", "billing_setups", "billing_entitlement_grants")
            .forEach { assertThat(count(it)).describedAs(it).isZero() }
    }

    private fun invite(workspaceId: String, inviterId: String, email: String): Pair<String, String> {
        val result = createWorkspaceInvitationService(
            CreateWorkspaceInvitationCommand(workspaceId, inviterId, email, WorkspaceMemberRole.MEMBER),
        )
        outboxDrain()
        val token = requireNotNull(recordingSender.lastEmail).acceptUrl.substringAfter("token=")
        return result.invitationId to token
    }

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))
}
