package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.RecordingInvitationEmailSenderConfig
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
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
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Import(RecordingInvitationEmailSenderConfig::class)
class AcceptWorkspaceInvitationByTokenServiceIT(
    private val acceptWorkspaceInvitationByTokenService: AcceptWorkspaceInvitationByTokenService,
    private val acceptWorkspaceInvitationService: AcceptWorkspaceInvitationService,
    private val createWorkspaceInvitationService: CreateWorkspaceInvitationService,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val recordingSender: RecordingInvitationEmailSender,
    @Qualifier("invitationEmailExecutor") private val emailExecutor: ThreadPoolTaskExecutor,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun resetRecorder() {
        awaitExecutorIdle()
        recordingSender.reset()
    }

    @Test
    fun `가입자가 토큰으로 수락하면 멤버가 되고 초대는 ACCEPTED가 된다`() {
        val f = fixture()
        val (invitationId, token) = invite(f, email = "invitee@heymoa.com")

        val result = acceptWorkspaceInvitationByTokenService(token, f.inviteeId)

        assertThat(result.status).isEqualTo(WorkspaceInvitationStatus.ACCEPTED)
        assertThat(result.workspaceId).isEqualTo(f.workspaceId)
        assertThat(workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(f.workspaceId, f.inviteeId)).isNotNull()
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
        assertThat(workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(f.workspaceId, strangerId)).isNotNull()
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
        workspaceMemberJpaRepository.save(
            WorkspaceMember(workspaceId = f.workspaceId, userId = f.inviteeId, role = WorkspaceMemberRole.MEMBER),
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

        assertThat(results.count { it == null }).isEqualTo(1)
        assertThat(results.filterNotNull()).allMatch { it is InvitationNotPendingException }
        val members = workspaceMemberJpaRepository.findAll()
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
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            recordingSender.lastEmail?.let { return it }
            Thread.sleep(50)
        }
        throw AssertionError("5초 안에 발송 핸들러가 호출되지 않았습니다")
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
        val workspaceId = requireNotNull(workspaceJpaRepository.save(Workspace.create("초대하는팀")).id)
        val workspaceBId = requireNotNull(workspaceJpaRepository.save(Workspace.create("내홈")).id)
        val adminId = requireNotNull(saveUser("관리자", "admin@heymoa.com", workspaceId).id)
        val inviteeId = requireNotNull(saveUser("피초대자", "invitee@heymoa.com", workspaceBId).id)
        workspaceMemberJpaRepository.save(WorkspaceMember(workspaceId, adminId, WorkspaceMemberRole.ADMIN))
        return Fixture(workspaceId, workspaceBId, adminId, inviteeId)
    }

    private fun saveUser(name: String, email: String, workspaceId: String): User =
        userJpaRepository.save(User(name = name, email = email, image = null, defaultWorkspaceId = workspaceId))

    private data class Fixture(
        val workspaceId: String,
        val workspaceBId: String,
        val adminId: String,
        val inviteeId: String,
    )
}
