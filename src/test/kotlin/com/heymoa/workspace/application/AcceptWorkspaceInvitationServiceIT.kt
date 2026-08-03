package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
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
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AcceptWorkspaceInvitationServiceIT(
    private val acceptWorkspaceInvitationService: AcceptWorkspaceInvitationService,
    private val cancelWorkspaceInvitationService: CancelWorkspaceInvitationService,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val jdbcTemplate: org.springframework.jdbc.core.JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `초대를 수락하면 멤버가 추가되고 기본 워크스페이스는 유지된다`() {
        val f = fixture()

        val result = acceptWorkspaceInvitationService(f.invitationId, f.inviteeId)

        assertThat(result.status).isEqualTo(WorkspaceInvitationStatus.ACCEPTED)
        val member = workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(f.workspaceAId, f.inviteeId)
        assertThat(member).isNotNull()
        assertThat(member!!.role).isEqualTo(WorkspaceMemberRole.MEMBER)
        val invitation = requireNotNull(workspaceInvitationRepository.findById(f.invitationId))
        assertThat(invitation.status).isEqualTo(WorkspaceInvitationStatus.ACCEPTED)
        val invitee = requireNotNull(userJpaRepository.findById(f.inviteeId).orElse(null))
        assertThat(invitee.defaultWorkspaceId).isEqualTo(f.workspaceBId)
    }

    @Test
    fun `없는 초대를 수락하면 InvitationNotFoundException`() {
        fixture()

        assertThatThrownBy { acceptWorkspaceInvitationService("01KZZZZZZZZZZ", "01KUSERZZZZZZ") }
            .isInstanceOf(InvitationNotFoundException::class.java)
    }

    @Test
    fun `invitee가 아닌 사용자는 수락할 수 없다`() {
        val f = fixture()
        val outsiderId = requireNotNull(saveUser("제3자", "outsider@heymoa.com", f.workspaceBId).id)

        assertThatThrownBy { acceptWorkspaceInvitationService(f.invitationId, outsiderId) }
            .isInstanceOf(InvitationAccessDeniedException::class.java)
    }

    @Test
    fun `PENDING이 아닌 초대는 수락할 수 없다`() {
        val f = fixture()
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
        val f = fixture()
        workspaceMemberJpaRepository.save(
            WorkspaceMember(workspaceId = f.workspaceAId, userId = f.inviteeId, role = WorkspaceMemberRole.MEMBER),
        )

        assertThatThrownBy { acceptWorkspaceInvitationService(f.invitationId, f.inviteeId) }
            .isInstanceOf(AlreadyWorkspaceMemberException::class.java)
    }

    @Test
    fun `만료된 초대는 수락하면 409가 나고 EXPIRED 전이가 남는다`() {
        val f = fixture()
        forceExpire(f.invitationId)

        assertThatThrownBy { acceptWorkspaceInvitationService(f.invitationId, f.inviteeId) }
            .isInstanceOf(InvitationExpiredException::class.java)
        assertThat(requireNotNull(workspaceInvitationRepository.findById(f.invitationId)).status)
            .isEqualTo(WorkspaceInvitationStatus.EXPIRED)
    }

    @Test
    fun `동시에 두 번 수락해도 멤버는 한 번만 추가된다`() {
        val f = fixture()
        val results = runConcurrently(
            { acceptWorkspaceInvitationService(f.invitationId, f.inviteeId) },
            { acceptWorkspaceInvitationService(f.invitationId, f.inviteeId) },
        )

        assertThat(results.count { it == null }).isEqualTo(1)
        assertThat(results.filterNotNull()).allMatch { it is InvitationNotPendingException }
        val members = workspaceMemberJpaRepository.findAll()
            .filter { it.workspaceId == f.workspaceAId && it.userId == f.inviteeId }
        assertThat(members).hasSize(1)
    }

    @Test
    fun `수락과 취소가 경합하면 한쪽만 성공한다`() {
        val f = fixture()
        val results = runConcurrently(
            { acceptWorkspaceInvitationService(f.invitationId, f.inviteeId) },
            { cancelWorkspaceInvitationService(f.workspaceAId, f.invitationId, f.adminId) },
        )

        // 진 쪽이 예상 밖 예외(예: 유니크 제약 위반)로 실패해도 최종 상태만 보면 통과하므로 결과까지 확인한다
        assertThat(results.count { it == null }).isEqualTo(1)
        assertThat(results.filterNotNull()).allMatch { it is InvitationNotPendingException }
        val invitation = requireNotNull(workspaceInvitationRepository.findById(f.invitationId))
        val member = workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(f.workspaceAId, f.inviteeId)
        when (invitation.status) {
            WorkspaceInvitationStatus.ACCEPTED -> assertThat(member).isNotNull()
            WorkspaceInvitationStatus.CANCELED -> assertThat(member).isNull()
            else -> throw AssertionError("경합 후 상태는 ACCEPTED 또는 CANCELED여야 합니다: ${invitation.status}")
        }
    }

    private fun forceExpire(invitationId: String) {
        jdbcTemplate.update(
            "UPDATE workspace_invitations SET expires_at = now() - interval '1 hour' WHERE id = ?",
            invitationId,
        )
    }

    private fun runConcurrently(vararg actions: () -> Unit): List<Throwable?> {
        val executor = Executors.newFixedThreadPool(actions.size)
        val ready = CountDownLatch(actions.size)
        val start = CountDownLatch(1)
        val futures = actions.map { action ->
            executor.submit<Throwable?> {
                ready.countDown()
                start.await()
                try {
                    action()
                    null
                } catch (e: Throwable) {
                    e
                }
            }
        }
        ready.await()
        start.countDown()
        val results = futures.map { it.get(10, TimeUnit.SECONDS) }
        executor.shutdown()
        return results
    }

    private fun fixture(): Fixture {
        val workspaceAId = requireNotNull(workspaceJpaRepository.save(Workspace.create("초대하는팀")).id)
        val workspaceBId = requireNotNull(workspaceJpaRepository.save(Workspace.create("내홈")).id)
        val adminId = requireNotNull(saveUser("관리자", "admin@heymoa.com", workspaceAId).id)
        val inviteeId = requireNotNull(saveUser("피초대자", "invitee@heymoa.com", workspaceBId).id)
        workspaceMemberJpaRepository.save(WorkspaceMember(workspaceAId, adminId, WorkspaceMemberRole.ADMIN))
        val invitationId = requireNotNull(
            workspaceInvitationRepository.save(
                WorkspaceInvitation.create(
                    workspaceId = workspaceAId,
                    inviterUserId = adminId,
                    inviteeUserId = inviteeId,
                    inviteeEmail = "invitee@heymoa.com",
                    tokenDigest = InvitationTokenCodec().issue().digest,
                    expiresAt = Instant.now().plus(Duration.ofDays(1)),
                    role = WorkspaceMemberRole.MEMBER,
                ),
            ).id,
        )
        return Fixture(workspaceAId, workspaceBId, adminId, inviteeId, invitationId)
    }

    private fun saveUser(name: String, email: String, workspaceId: String): User =
        userJpaRepository.save(User(name = name, email = email, image = null, defaultWorkspaceId = workspaceId))

    private data class Fixture(
        val workspaceAId: String,
        val workspaceBId: String,
        val adminId: String,
        val inviteeId: String,
        val invitationId: String,
    )
}
