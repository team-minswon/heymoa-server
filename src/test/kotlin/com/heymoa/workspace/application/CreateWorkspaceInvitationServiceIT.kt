package com.heymoa.workspace.application

import com.heymoa.notification.domain.NotificationType
import com.heymoa.notification.infra.persistence.NotificationJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.RecordingInvitationEmailSenderConfig
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.DuplicatePendingInvitationException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import com.ninjasquad.springmockk.SpykBean
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

@Import(RecordingInvitationEmailSenderConfig::class)
class CreateWorkspaceInvitationServiceIT(
    private val createWorkspaceInvitationService: CreateWorkspaceInvitationService,
    private val notificationJpaRepository: NotificationJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val recordingSender: RecordingInvitationEmailSender,
    @Qualifier("invitationEmailExecutor") private val emailExecutor: ThreadPoolTaskExecutor,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @SpykBean
    private lateinit var workspaceInvitationRepository: WorkspaceInvitationRepository

    @BeforeEach
    fun resetRecorder() {
        // 이전 테스트가 큐에 남긴 발송 작업이 reset 뒤에 도착해 기록을 오염시키지 않게,
        // executor가 빌 때까지 기다린 뒤 지운다
        awaitExecutorIdle()
        recordingSender.reset()
    }

    private fun awaitExecutorIdle() {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            val pool = emailExecutor.threadPoolExecutor
            if (pool.queue.isEmpty() && pool.activeCount == 0) return
            Thread.sleep(20)
        }
        throw AssertionError("5초 안에 발송 executor가 비지 않았습니다")
    }

    @Test
    fun `ADMIN이 가입된 사용자를 초대하면 초대와 알림이 함께 저장된다`() {
        val f = fixture()

        val result = createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com"))

        assertThat(result.status).isEqualTo(WorkspaceInvitationStatus.PENDING)
        assertThat(result.inviteeUserId).isEqualTo(f.inviteeId)
        assertThat(workspaceInvitationRepository.findById(result.invitationId)).isNotNull()
        val notifications = notificationJpaRepository.findAll().filter { it.userId == f.inviteeId }
        assertThat(notifications).hasSize(1)
        assertThat(notifications.first().type).isEqualTo(NotificationType.WORKSPACE_INVITATION)
        assertThat(notifications.first().resourceId).isEqualTo(result.invitationId)
    }

    @Test
    fun `ADMIN이 아니면 초대를 생성할 수 없다`() {
        val f = fixture(inviterRole = WorkspaceMemberRole.MEMBER)

        assertThatThrownBy { createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com")) }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }

    @Test
    fun `저장된 이메일에 대소문자가 섞여 있어도 가입자를 찾아 초대한다`() {
        // users.email은 OAuth 값 그대로 저장된다 — 입력만 정규화하면 조회가 어긋난다
        val f = fixture()
        val mixedId = requireNotNull(saveUser("혼합케이스", "Mixed@HeyMoa.com", f.workspaceId).id)

        val result = createWorkspaceInvitationService(f.command(email = "mixed@heymoa.com"))

        assertThat(result.inviteeUserId).isEqualTo(mixedId)
    }

    @Test
    fun `미가입 이메일이면 유저 연결·알림 없이 초대를 저장한다`() {
        val f = fixture()

        val result = createWorkspaceInvitationService(f.command(email = "stranger@heymoa.com"))

        val invitation = requireNotNull(workspaceInvitationRepository.findById(result.invitationId))
        assertThat(invitation.inviteeUserId).isNull()
        assertThat(invitation.inviteeEmail).isEqualTo("stranger@heymoa.com")
        assertThat(notificationJpaRepository.findAll()).isEmpty()
    }

    @Test
    fun `이메일은 trim·소문자로 정규화해 저장한다`() {
        val f = fixture()

        val result = createWorkspaceInvitationService(f.command(email = "  Stranger@HeyMoa.App "))

        val invitation = requireNotNull(workspaceInvitationRepository.findById(result.invitationId))
        assertThat(invitation.inviteeEmail).isEqualTo("stranger@heymoa.app")
    }

    @Test
    fun `만료된 PENDING 초대는 EXPIRED로 밀어내고 재초대한다`() {
        val f = fixture()
        val first = createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com"))
        forceExpire(first.invitationId)

        val second = createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com"))

        assertThat(requireNotNull(workspaceInvitationRepository.findById(first.invitationId)).status)
            .isEqualTo(WorkspaceInvitationStatus.EXPIRED)
        assertThat(requireNotNull(workspaceInvitationRepository.findById(second.invitationId)).status)
            .isEqualTo(WorkspaceInvitationStatus.PENDING)
    }

    @Test
    fun `초대를 저장하면 커밋 후 발송 핸들러가 토큰 링크를 받는다`() {
        val f = fixture()

        createWorkspaceInvitationService(f.command(email = "stranger@heymoa.com"))

        val email = awaitSentEmail()
        assertThat(email.to).isEqualTo("stranger@heymoa.com")
        assertThat(email.workspaceName).isEqualTo("제품팀")
        assertThat(email.inviterName).isEqualTo("초대자")
        assertThat(email.acceptUrl).contains("/invite?token=")
    }

    @Test
    fun `초대 저장이 실패하면 발송 핸들러가 호출되지 않는다`() {
        // AFTER_COMMIT 검증 — 트랜잭션이 롤백되면 이벤트도 버려진다
        val f = fixture()
        workspaceMemberJpaRepository.save(WorkspaceMember(f.workspaceId, f.inviteeId, WorkspaceMemberRole.MEMBER))

        assertThatThrownBy { createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com")) }
            .isInstanceOf(AlreadyWorkspaceMemberException::class.java)
        assertThat(recordingSender.lastEmail).isNull()
    }

    @Test
    fun `이미 멤버인 사용자는 초대할 수 없다`() {
        val f = fixture()
        workspaceMemberJpaRepository.save(WorkspaceMember(f.workspaceId, f.inviteeId, WorkspaceMemberRole.MEMBER))

        assertThatThrownBy { createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com")) }
            .isInstanceOf(AlreadyWorkspaceMemberException::class.java)
    }

    @Test
    fun `PENDING 초대가 이미 있으면 중복 초대를 거부한다`() {
        val f = fixture()
        createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com"))

        assertThatThrownBy { createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com")) }
            .isInstanceOf(DuplicatePendingInvitationException::class.java)
    }

    @Test
    fun `동시 생성 경합이 유니크 제약에 걸리면 중복 초대 예외로 변환한다`() {
        val f = fixture()
        createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com"))
        every { workspaceInvitationRepository.findPendingForUpdate(f.workspaceId, "invitee@heymoa.com") } returns null

        assertThatThrownBy { createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com")) }
            .isInstanceOf(DuplicatePendingInvitationException::class.java)
    }

    @Test
    fun `거절된 초대가 있으면 새 초대를 다시 생성할 수 있다`() {
        val f = fixture()
        val first = createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com"))
        requireNotNull(workspaceInvitationRepository.findById(first.invitationId)).also {
            it.decline()
            workspaceInvitationRepository.save(it)
        }

        val second = createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com"))

        assertThat(second.status).isEqualTo(WorkspaceInvitationStatus.PENDING)
        assertThat(second.invitationId).isNotEqualTo(first.invitationId)
    }

    private fun fixture(inviterRole: WorkspaceMemberRole = WorkspaceMemberRole.ADMIN): Fixture {
        val workspaceId = requireNotNull(workspaceJpaRepository.save(Workspace.create("제품팀")).id)
        val inviterId = requireNotNull(saveUser("초대자", "inviter@heymoa.com", workspaceId).id)
        val inviteeId = requireNotNull(saveUser("피초대자", "invitee@heymoa.com", workspaceId).id)
        workspaceMemberJpaRepository.save(WorkspaceMember(workspaceId, inviterId, inviterRole))
        return Fixture(workspaceId, inviterId, inviteeId)
    }

    private fun saveUser(name: String, email: String, workspaceId: String): User =
        userJpaRepository.save(User(name = name, email = email, image = null, defaultWorkspaceId = workspaceId))

    // 발송은 전용 executor에서 비동기로 돈다 — 커밋 직후 잠깐 기다린다
    private fun awaitSentEmail(): InvitationEmail {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            recordingSender.lastEmail?.let { return it }
            Thread.sleep(50)
        }
        throw AssertionError("5초 안에 발송 핸들러가 호출되지 않았습니다")
    }

    private fun forceExpire(invitationId: String) {
        jdbcTemplate.update(
            "UPDATE workspace_invitations SET expires_at = now() - interval '1 hour' WHERE id = ?",
            invitationId,
        )
    }

    private data class Fixture(val workspaceId: String, val inviterId: String, val inviteeId: String) {
        fun command(email: String, role: WorkspaceMemberRole = WorkspaceMemberRole.MEMBER) =
            CreateWorkspaceInvitationCommand(
                workspaceId = workspaceId,
                inviterUserId = inviterId,
                email = email,
                role = role,
            )
    }
}
