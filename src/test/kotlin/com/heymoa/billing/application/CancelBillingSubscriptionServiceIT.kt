package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingNotAvailableException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.workspace.application.ChangeWorkspaceMemberRoleService
import com.heymoa.workspace.application.LeaveWorkspaceService
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration

/** 해지 예약과 재개(APP-1559). PG 를 부르지 않는 명령이고 root version 으로 낡은 명령을 거른다. */
class CancelBillingSubscriptionServiceIT(
    private val cancelBillingSubscriptionService: CancelBillingSubscriptionService,
    private val resumeBillingSubscriptionService: ResumeBillingSubscriptionService,
    private val getWorkspaceBillingService: GetWorkspaceBillingService,
    private val changeWorkspaceMemberRoleService: ChangeWorkspaceMemberRoleService,
    private val leaveWorkspaceService: LeaveWorkspaceService,
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val subscriptions: SubscriptionRepository,
    private val scenario: BillingScenario,
    private val pg: ScriptedBillingProvider,
    private val enforced: EnforcedBillingWorkspaces,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `해지를 예약하면 PG 를 부르지 않고 기간 끝에 청구 없이 ENDED 가 된다`() {
        val team = scenario.team()
        val root = purchased(team)
        val requests = pg.chargeRequests.get()

        val canceled = cancelBillingSubscriptionService(command(team, root, "cancel-1"))

        assertThat(canceled.cancelAtPeriodEnd).isTrue()
        assertThat(canceled.status).isEqualTo(SubscriptionStatus.ACTIVE)
        val end = requireNotNull(root.currentPeriod).end
        runBillingRenewalTickService(end)
        runBillingTickService(end + Duration.ofSeconds(1))
        val ended = current(root)
        assertThat(ended.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(ended.closedReason).isEqualTo(SubscriptionClosedReason.EXPIRED)
        // 종료 알림은 갱신 거절로 끝날 때만이다(APP-1560)
        assertThat(count("notifications WHERE type = 'SUBSCRIPTION_ENDED_UNPAID'")).isZero()
        assertThat(pg.chargeRequests.get()).isEqualTo(requests)
        assertThat(count("billing_cycles WHERE kind = 'RENEWAL'")).isZero()
    }

    @Test
    fun `기간 안에 재개하면 해지 예약이 풀리고 기간 끝에 갱신된다`() {
        val team = scenario.team()
        val root = purchased(team)
        val canceled = cancelBillingSubscriptionService(command(team, root, "cancel-1"))

        val resumed = resumeBillingSubscriptionService(command(team, root, "resume-1", canceled.version))

        assertThat(resumed.cancelAtPeriodEnd).isFalse()
        val end = requireNotNull(root.currentPeriod).end
        runBillingRenewalTickService(end)
        runBillingTickService(end + Duration.ofSeconds(1))
        assertThat(current(root).currentPeriod).isEqualTo(root.nextPeriod())
    }

    @Test
    fun `옛 해지 명령의 재전송은 그 뒤 재개를 덮지 않고 낡은 버전의 새 해지는 거절한다`() {
        val team = scenario.team()
        val root = purchased(team)
        val cancel = command(team, root, "cancel-1")
        val canceled = cancelBillingSubscriptionService(cancel)
        resumeBillingSubscriptionService(command(team, root, "resume-1", canceled.version))

        val replayed = cancelBillingSubscriptionService(cancel)

        assertThat(replayed.cancelAtPeriodEnd).isFalse()
        assertThat(current(root).cancelAtPeriodEnd).isFalse()
        assertThatThrownBy { cancelBillingSubscriptionService(command(team, root, "cancel-2", root.version)) }
            .isInstanceOf(BillingStateChangedException::class.java)
    }

    /** 재전송 확인은 ADMIN 확인 뒤에 있다. 그 사이 강등됐으면 같은 키라도 앞 결과를 돌려주지 않는다(V03 G8). */
    @Test
    fun `해지를 예약한 ADMIN 이 강등된 뒤 같은 요청 키를 다시 보내면 403 이다`() {
        val team = scenario.team(admins = 2)
        val root = purchased(team)
        val other = team.adminIds[1]
        val cancel = command(team, root, "cancel-1", userId = other)
        cancelBillingSubscriptionService(cancel)
        changeWorkspaceMemberRoleService(team.workspaceId, team.adminId, other, WorkspaceMemberRole.MEMBER)

        assertThatThrownBy { cancelBillingSubscriptionService(cancel) }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }

    @Test
    fun `카드 등록자가 ADMIN 인 동안은 다른 ADMIN 도 재개하고 화면도 재개를 보인다`() {
        val team = scenario.team(admins = 2)
        val root = purchased(team)
        val other = team.adminIds[1]
        val canceled = cancelBillingSubscriptionService(command(team, root, "cancel-1", userId = other))
        assertThat(getWorkspaceBillingService(team.workspaceId, other).allowedActions)
            .contains(BillingAction.RESUME_SUBSCRIPTION)

        val resumed = resumeBillingSubscriptionService(command(team, root, "resume-1", canceled.version, other))

        assertThat(resumed.cancelAtPeriodEnd).isFalse()
        assertThat(current(root).cancelAtPeriodEnd).isFalse()
    }

    /**
     * 해지 예약과 청구 중단은 같은 열(cancel_at_period_end)을 쓴다. 카드 등록자가 강등되거나 나가 청구가 멈춘 구독은 남은 ADMIN 이
     * 재개해도 풀리지 않는다 — 카드가 REVOKED 라 지금과 같이 409 다.
     */
    @Test
    fun `카드 등록자가 강등되거나 나가 청구가 멈춘 구독은 남은 ADMIN 이 재개할 수 없다`() {
        val demoted = scenario.team(admins = 2)
        val demotedRoot = purchased(demoted)
        changeWorkspaceMemberRoleService(
            demoted.workspaceId,
            demoted.adminIds[1],
            demoted.adminId,
            WorkspaceMemberRole.MEMBER,
        )
        assertHaltedAndNotResumable(demoted, demotedRoot)

        val left = scenario.team(admins = 2)
        val leftRoot = purchased(left)
        leaveWorkspaceService(left.workspaceId, left.adminId, left.name)
        assertHaltedAndNotResumable(left, leftRoot)
    }

    @Test
    fun `ADMIN 이 아니거나 기간이 끝난 뒤에는 해지·재개를 받지 않는다`() {
        val team = scenario.team()
        val root = purchased(team)
        val canceled = cancelBillingSubscriptionService(command(team, root, "cancel-1"))

        assertThatThrownBy {
            resumeBillingSubscriptionService(command(team, root, "resume-1", canceled.version, team.memberId))
        }.isInstanceOf(WorkspaceAccessDeniedException::class.java)

        jdbcTemplate.update(
            "UPDATE billing_subscriptions SET current_period_end = now() - interval '1 second', " +
                "current_period_start = now() - interval '1 day' WHERE id = ?",
            root.id,
        )
        assertThatThrownBy { resumeBillingSubscriptionService(command(team, root, "resume-2", canceled.version)) }
            .isInstanceOf(BillingStateChangedException::class.java)
    }

    /** 수동 확인이 걸려도 해지 예약(PG 호출 없음)은 받는다. 재개는 다음 청구를 되살리므로 받지 않고, 화면도 같은 규칙으로 보인다(V01 1-6). */
    @Test
    fun `수동 확인 중에도 해지 예약은 받고 재개는 거절한다`() {
        val team = scenario.team()
        val root = purchased(team)
        jdbcTemplate.update(
            "UPDATE billing_payment_attempts SET requires_manual_review = true WHERE subscription_id = ?",
            root.id,
        )
        val before = getWorkspaceBillingService(team.workspaceId, team.adminId).allowedActions
        assertThat(before).contains(BillingAction.REFRESH_STATUS, BillingAction.CANCEL_SUBSCRIPTION)
        assertThat(before).doesNotContain(BillingAction.CHANGE_CARD, BillingAction.START_PURCHASE)

        val canceled = cancelBillingSubscriptionService(command(team, root, "cancel-1"))

        assertThat(canceled.cancelAtPeriodEnd).isTrue()
        val after = getWorkspaceBillingService(team.workspaceId, team.adminId).allowedActions
        assertThat(after).doesNotContain(BillingAction.CANCEL_SUBSCRIPTION, BillingAction.RESUME_SUBSCRIPTION)
        assertThatThrownBy { resumeBillingSubscriptionService(command(team, root, "resume-1", canceled.version)) }
            .isInstanceOf(BillingInProgressException::class.java)
        assertThat(current(root).cancelAtPeriodEnd).isTrue()
    }

    /** 집행 목록은 새 구매를 시작할 수 있는가만 가른다. 목록에서 뺀 유료 공간의 고객은 조회·해지·재개·카드 변경을 그대로 한다. */
    @Test
    fun `집행 목록에서 뺀 유료 공간도 조회·해지·재개·카드 변경은 되고 새 구매만 BILLING_NOT_AVAILABLE 이다`() {
        val team = scenario.team()
        val root = purchased(team)
        enforced.release(team.workspaceId)
        try {
            val billing = getWorkspaceBillingService(team.workspaceId, team.adminId)
            assertThat(billing.enforced).isTrue()
            assertThat(billing.status).isEqualTo(SubscriptionStatus.ACTIVE)
            assertThat(billing.allowedActions).contains(BillingAction.CANCEL_SUBSCRIPTION, BillingAction.CHANGE_CARD)

            val canceled = cancelBillingSubscriptionService(command(team, root, "cancel-1"))
            assertThat(canceled.cancelAtPeriodEnd).isTrue()
            val resumed = resumeBillingSubscriptionService(command(team, root, "resume-1", canceled.version))
            assertThat(resumed.cancelAtPeriodEnd).isFalse()
            assertThat(scenario.create(team, purpose = SetupPurpose.REPLACE).purpose).isEqualTo(SetupPurpose.REPLACE)

            assertThatThrownBy { scenario.create(team) }.isInstanceOf(BillingNotAvailableException::class.java)
        } finally {
            enforced.enforce(team.workspaceId)
        }
    }

    private fun assertHaltedAndNotResumable(team: BillingScenario.Team, root: Subscription) {
        val halted = current(root)
        assertThat(halted.cancelAtPeriodEnd).isTrue()
        val remaining = team.adminIds[1]
        assertThat(getWorkspaceBillingService(team.workspaceId, remaining).allowedActions)
            .doesNotContain(BillingAction.RESUME_SUBSCRIPTION)
        assertThatThrownBy {
            resumeBillingSubscriptionService(command(team, root, "resume-halted", halted.version, remaining))
        }.isInstanceOf(BillingStateChangedException::class.java)
        assertThat(current(root).cancelAtPeriodEnd).isTrue()
    }

    private fun command(
        team: BillingScenario.Team,
        root: Subscription,
        requestKey: String,
        version: Long = root.version,
        userId: String = team.adminId,
    ) = ChangeBillingSubscriptionCommand(team.workspaceId, userId, requestKey, version)

    private fun purchased(team: BillingScenario.Team): Subscription {
        scenario.completed(team)
        runBillingTickService()
        return requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
    }

    private fun current(root: Subscription): Subscription =
        requireNotNull(subscriptions.findById(requireNotNull(root.id)))

    private fun count(tableAndWhere: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $tableAndWhere", Int::class.java))
}
