package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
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
        runConcurrently(
            { acceptWorkspaceInvitationService(f.invitationId, f.inviteeId) },
            { cancelWorkspaceInvitationService(f.workspaceAId, f.invitationId, f.adminId) },
        )

        val invitation = requireNotNull(workspaceInvitationRepository.findById(f.invitationId))
        val member = workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(f.workspaceAId, f.inviteeId)
        when (invitation.status) {
            WorkspaceInvitationStatus.ACCEPTED -> assertThat(member).isNotNull()
            WorkspaceInvitationStatus.CANCELED -> assertThat(member).isNull()
            else -> throw AssertionError("경합 후 상태는 ACCEPTED 또는 CANCELED여야 합니다: ${invitation.status}")
        }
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
                WorkspaceInvitation.create(workspaceAId, adminId, inviteeId, WorkspaceMemberRole.MEMBER),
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
