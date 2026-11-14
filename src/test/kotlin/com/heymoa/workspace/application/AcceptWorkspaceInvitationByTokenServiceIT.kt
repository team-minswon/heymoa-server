package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.UserStore
import com.heymoa.support.fixture.WorkspaceMemberStore
import com.heymoa.support.fixture.WorkspaceStore
import com.heymoa.support.outbox.OutboxDrain
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.InvitationEmailMismatchException
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class AcceptWorkspaceInvitationByTokenServiceIT(
    private val acceptWorkspaceInvitationByTokenService: AcceptWorkspaceInvitationByTokenService,
    private val acceptWorkspaceInvitationService: AcceptWorkspaceInvitationService,
    private val createWorkspaceInvitationService: CreateWorkspaceInvitationService,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceStore: WorkspaceStore,
    private val workspaceMemberStore: WorkspaceMemberStore,
    private val userStore: UserStore,
    private val recordingSender: RecordingInvitationEmailSender,
    private val outboxDrain: OutboxDrain,
    private val jdbcTemplate: JdbcTemplate,
    private val enforced: EnforcedBillingWorkspaces,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun resetRecorder() {
        outboxDrain()
        recordingSender.reset()
    }

    @Test
    fun `결제 집행 공간의 초대를 토큰으로 수락해도 결제·동의 행을 만들지 않는다`() {
        val f = fixture()
        enforced.enforce(f.workspaceId)
        try {
            val (_, token) = invite(f, email = "invitee@heymoa.com")
            val before = billingAndConsentRows()

            acceptWorkspaceInvitationByTokenService(token, f.inviteeId)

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
    fun `가입자가 토큰으로 수락하면 멤버가 되고 초대는 ACCEPTED가 된다`() {
        val f = fixture()
        val (invitationId, token) = invite(f, email = "invitee@heymoa.com")

        val result = acceptWorkspaceInvitationByTokenService(token, f.inviteeId)

        assertThat(result.status).isEqualTo(WorkspaceInvitationStatus.ACCEPTED)
        assertThat(result.workspaceId).isEqualTo(f.workspaceId)
        assertThat(workspaceMemberStore.findByWorkspaceIdAndUserId(f.workspaceId, f.inviteeId)).isNotNull()
        assertThat(requireNotNull(workspaceInvitationRepository.findById(invitationId)).status)
            .isEqualTo(WorkspaceInvitationStatus.ACCEPTED)
    }

    @Test
    fun `미가입자 초대를 새 가입자가 수락하면 유저가 연결된다`() {
        val f = fixture()
        val (invitationId, token) = invite(f, email = "stranger@heymoa.com")
        // 초대 후 가입(구글 OAuth 자동 가입을 리포지토리 저장으로 대체)
        val strangerId = requireNotNull(saveUser("낯선이", "stranger@heymoa.com", f.workspaceBId).id)

        val result = acceptWorkspaceInvitationByTokenService(token, strangerId)

        assertThat(result.status).isEqualTo(WorkspaceInvitationStatus.ACCEPTED)
        val invitation = requireNotNull(workspaceInvitationRepository.findById(invitationId))
        assertThat(invitation.inviteeUserId).isEqualTo(strangerId)
        assertThat(workspaceMemberStore.findByWorkspaceIdAndUserId(f.workspaceId, strangerId)).isNotNull()
    }

    @Test
    fun `없는 토큰이면 InvitationNotFoundException`() {
        val f = fixture()

        assertThatThrownBy { acceptWorkspaceInvitationByTokenService("no-such-token", f.inviteeId) }
            .isInstanceOf(InvitationNotFoundException::class.java)
    }

    @Test
    fun `만료된 초대는 409를 내고 EXPIRED 전이가 DB에 남는다`() {
        val f = fixture()
        val (invitationId, token) = invite(f, email = "invitee@heymoa.com")
        forceExpire(invitationId)

        assertThatThrownBy { acceptWorkspaceInvitationByTokenService(token, f.inviteeId) }
            .isInstanceOf(InvitationExpiredException::class.java)
        // noRollbackFor 검증 — 예외가 났어도 전이는 커밋된다
        assertThat(requireNotNull(workspaceInvitationRepository.findById(invitationId)).status)
            .isEqualTo(WorkspaceInvitationStatus.EXPIRED)
    }

    @Test
    fun `초대 이메일과 다른 계정은 수락할 수 없다`() {
        val f = fixture()
        val (_, token) = invite(f, email = "invitee@heymoa.com")
        val otherId = requireNotNull(saveUser("다른계정", "other@heymoa.com", f.workspaceBId).id)

        assertThatThrownBy { acceptWorkspaceInvitationByTokenService(token, otherId) }
            .isInstanceOf(InvitationEmailMismatchException::class.java)
    }

    @Test
    fun `계정 이메일 대소문자가 달라도 일치로 판정한다`() {
        val f = fixture()
        val (_, token) = invite(f, email = "cased@heymoa.com")
        val casedId = requireNotNull(saveUser("혼합케이스", "Cased@HeyMoa.com", f.workspaceBId).id)

        val result = acceptWorkspaceInvitationByTokenService(token, casedId)

        assertThat(result.status).isEqualTo(WorkspaceInvitationStatus.ACCEPTED)
    }

    @Test
    fun `이미 멤버면 남은 PENDING 초대를 토큰으로 수락할 수 없다`() {
        val f = fixture()
        val (_, token) = invite(f, email = "invitee@heymoa.com")
        workspaceMemberStore.save(
            WorkspaceMember.create(
                workspaceId = f.workspaceId,
                userId = f.inviteeId,
                role = WorkspaceMemberRole.MEMBER,
            ),
        )

        assertThatThrownBy { acceptWorkspaceInvitationByTokenService(token, f.inviteeId) }
            .isInstanceOf(AlreadyWorkspaceMemberException::class.java)
    }

    @Test
    fun `토큰 수락과 인앱 수락이 경합하면 한쪽만 성공한다`() {
        val f = fixture()
        val (invitationId, token) = invite(f, email = "invitee@heymoa.com")

        val results = runConcurrently(
            { acceptWorkspaceInvitationByTokenService(token, f.inviteeId) },
            { acceptWorkspaceInvitationService(invitationId, f.inviteeId) },
        )

        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat(results.mapNotNull { it.exceptionOrNull() }).allMatch { it is InvitationNotPendingException }
        val members = workspaceMemberStore.findAll()
            .filter { it.workspaceId == f.workspaceId && it.userId == f.inviteeId }
        assertThat(members).hasSize(1)
    }

    private fun invite(f: Fixture, email: String): Pair<String, String> {
        val result = createWorkspaceInvitationService(
            CreateWorkspaceInvitationCommand(
                workspaceId = f.workspaceId,
                inviterUserId = f.adminId,
                email = email,
                role = WorkspaceMemberRole.MEMBER,
            ),
        )
        val acceptUrl = awaitSentEmail().acceptUrl
        val token = acceptUrl.substringAfter("token=")
        return result.invitationId to token
    }

    private fun awaitSentEmail(): com.heymoa.workspace.application.InvitationEmail {
        outboxDrain()
        return requireNotNull(recordingSender.lastEmail) { "발송 핸들러가 호출되지 않았습니다" }
    }

    private fun forceExpire(invitationId: String) {
        jdbcTemplate.update(
            "UPDATE workspace_invitations SET expires_at = now() - interval '1 hour' WHERE id = ?",
            invitationId,
        )
    }

    private fun fixture(): Fixture {
        val workspaceId = requireNotNull(workspaceStore.save(Workspace.create("초대하는팀")).id)
        val workspaceBId = requireNotNull(workspaceStore.save(Workspace.create("내홈")).id)
        val adminId = requireNotNull(saveUser("관리자", "admin@heymoa.com", workspaceId).id)
        val inviteeId = requireNotNull(saveUser("피초대자", "invitee@heymoa.com", workspaceBId).id)
        workspaceMemberStore.save(WorkspaceMember.create(workspaceId, adminId, WorkspaceMemberRole.ADMIN))
        return Fixture(workspaceId, workspaceBId, adminId, inviteeId)
    }

    private fun saveUser(name: String, email: String, workspaceId: String): User =
        userStore.save(User.create(name = name, email = email, image = null))

    private data class Fixture(
        val workspaceId: String,
        val workspaceBId: String,
        val adminId: String,
        val inviteeId: String,
    )
}
