package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.WorkspaceMemberStore
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant

class AcceptWorkspaceInvitationServiceIT(
    private val acceptWorkspaceInvitationService: AcceptWorkspaceInvitationService,
    private val cancelWorkspaceInvitationService: CancelWorkspaceInvitationService,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceMemberStore: WorkspaceMemberStore,
    private val fixtures: Fixtures,
    private val enforced: EnforcedBillingWorkspaces,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `결제 집행 공간의 초대를 수락해도 결제·동의 행을 만들지 않는다`() {
        val f = fixtures.pendingInvitation()
        enforced.enforce(f.workspaceId)
        try {
            val before = billingAndConsentRows()

            acceptWorkspaceInvitationService(f.invitationId, f.inviteeId)

            assertThat(billingAndConsentRows()).isEqualTo(before)
        } finally {
            enforced.release(f.workspaceId)
        }
    }

    // APP-1559: 초대 수락은 구독·카드 등록·동의 기록을 만들지 않는다(결제 동의는 주문서 동의뿐이다)
    private fun billingAndConsentRows(): Long = requireNotNull(
        jdbcTemplate.queryForObject(
            "SELECT (SELECT count(*) FROM billing_subscriptions) + (SELECT count(*) FROM billing_setups) + " +
                "(SELECT count(*) FROM billing_commands) + (SELECT count(*) FROM billing_entitlement_grants) + " +
                "(SELECT count(*) FROM billing_payment_methods) + (SELECT count(*) FROM user_consents) + " +
                "(SELECT count(*) FROM marketing_consents)",
            Long::class.java,
        ),
    )

    @Test
    fun `초대를 수락하면 멤버가 추가된다`() {
        val f = fixtures.pendingInvitation()

        val result = acceptWorkspaceInvitationService(f.invitationId, f.inviteeId)

        assertThat(result.status).isEqualTo(WorkspaceInvitationStatus.ACCEPTED)
        val member = workspaceMemberStore.findByWorkspaceIdAndUserId(f.workspaceId, f.inviteeId)
        assertThat(member).isNotNull()
        assertThat(member!!.role).isEqualTo(WorkspaceMemberRole.MEMBER)
        val invitation = requireNotNull(workspaceInvitationRepository.findById(f.invitationId))
        assertThat(invitation.status).isEqualTo(WorkspaceInvitationStatus.ACCEPTED)
    }

    @Test
    fun `없는 초대를 수락하면 InvitationNotFoundException`() {
        fixtures.pendingInvitation()

        assertThatThrownBy { acceptWorkspaceInvitationService("01KZZZZZZZZZZ", "01KUSERZZZZZZ") }
            .isInstanceOf(InvitationNotFoundException::class.java)
    }

    @Test
    fun `invitee가 아닌 사용자는 수락할 수 없다`() {
        val f = fixtures.pendingInvitation()
        val outsiderId = requireNotNull(fixtures.user("제3자").id)

        assertThatThrownBy { acceptWorkspaceInvitationService(f.invitationId, outsiderId) }
            .isInstanceOf(InvitationAccessDeniedException::class.java)
    }

    @Test
    fun `PENDING이 아닌 초대는 수락할 수 없다`() {
        val f = fixtures.pendingInvitation()
        requireNotNull(workspaceInvitationRepository.findById(f.invitationId)).also {
            it.cancel()
            workspaceInvitationRepository.save(it)
        }

        assertThatThrownBy { acceptWorkspaceInvitationService(f.invitationId, f.inviteeId) }
            .isInstanceOf(InvitationNotPendingException::class.java)
    }

    @Test
    fun `이미 멤버면 남은 PENDING 초대를 수락할 수 없다`() {
        // 초대 생성과 수락이 경합하면 이미 멤버인 사용자에게 PENDING 초대가 남을 수 있다 —
        // 그 초대를 눌렀을 때 유니크 제약 500이 아니라 409가 나와야 한다
        val f = fixtures.pendingInvitation()
        workspaceMemberStore.save(
            WorkspaceMember.create(
                workspaceId = f.workspaceId,
                userId = f.inviteeId,
                role = WorkspaceMemberRole.MEMBER,
            ),
        )

        assertThatThrownBy { acceptWorkspaceInvitationService(f.invitationId, f.inviteeId) }
            .isInstanceOf(AlreadyWorkspaceMemberException::class.java)
    }

    @Test
    fun `만료된 초대는 수락하면 409가 나고 EXPIRED 전이가 남는다`() {
        val f = fixtures.pendingInvitation(expiresAt = Instant.now().minus(Duration.ofHours(1)))

        assertThatThrownBy { acceptWorkspaceInvitationService(f.invitationId, f.inviteeId) }
            .isInstanceOf(InvitationExpiredException::class.java)
        assertThat(requireNotNull(workspaceInvitationRepository.findById(f.invitationId)).status)
            .isEqualTo(WorkspaceInvitationStatus.EXPIRED)
    }

    @Test
    fun `동시에 두 번 수락해도 멤버는 한 번만 추가된다`() {
        val f = fixtures.pendingInvitation()
        val results = runConcurrently(
            { acceptWorkspaceInvitationService(f.invitationId, f.inviteeId) },
            { acceptWorkspaceInvitationService(f.invitationId, f.inviteeId) },
        )

        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat(results.mapNotNull { it.exceptionOrNull() }).allMatch { it is InvitationNotPendingException }
        val members = workspaceMemberStore.findAll()
            .filter { it.workspaceId == f.workspaceId && it.userId == f.inviteeId }
        assertThat(members).hasSize(1)
    }

    @Test
    fun `수락과 취소가 경합하면 한쪽만 성공한다`() {
        val f = fixtures.pendingInvitation()
        val results = runConcurrently(
            { acceptWorkspaceInvitationService(f.invitationId, f.inviteeId) },
            { cancelWorkspaceInvitationService(f.workspaceId, f.invitationId, f.adminId) },
        )

        // 진 쪽이 예상 밖 예외(예: 유니크 제약 위반)로 실패해도 최종 상태만 보면 통과하므로 결과까지 확인한다
        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat(results.mapNotNull { it.exceptionOrNull() }).allMatch { it is InvitationNotPendingException }
        val invitation = requireNotNull(workspaceInvitationRepository.findById(f.invitationId))
        val member = workspaceMemberStore.findByWorkspaceIdAndUserId(f.workspaceId, f.inviteeId)
        when (invitation.status) {
            WorkspaceInvitationStatus.ACCEPTED -> assertThat(member).isNotNull()
            WorkspaceInvitationStatus.CANCELED -> assertThat(member).isNull()
            else -> throw AssertionError("경합 후 상태는 ACCEPTED 또는 CANCELED여야 합니다: ${invitation.status}")
        }
    }
}
