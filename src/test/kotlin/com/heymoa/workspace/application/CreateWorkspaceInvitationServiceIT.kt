package com.heymoa.workspace.application

import com.heymoa.notification.domain.NotificationType
import com.heymoa.notification.infra.persistence.NotificationJpaRepository
import com.heymoa.shared.infra.InvitationRateLimitProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.WorkspaceMemberStore
import com.heymoa.support.outbox.OutboxDrain
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.DuplicatePendingInvitationException
import com.heymoa.workspace.application.exception.InvitationRateLimitedException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration

class CreateWorkspaceInvitationServiceIT(
    private val createWorkspaceInvitationService: CreateWorkspaceInvitationService,
    private val notificationJpaRepository: NotificationJpaRepository,
    private val workspaceMemberStore: WorkspaceMemberStore,
    private val recordingSender: RecordingInvitationEmailSender,
    private val outboxDrain: OutboxDrain,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val rateLimit: InvitationRateLimitProperties,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun resetRecorder() {
        // 이전 테스트가 큐에 남긴 발송 작업이 reset 뒤에 도착해 기록을 오염시키지 않게,
        // executor가 빌 때까지 기다린 뒤 지운다
        outboxDrain()
        recordingSender.reset()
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
        assertThat(notifications.first().type).isEqualTo(NotificationType.WORKSPACE_INVITATION.name)
        assertThat(notifications.first().resourceId).isEqualTo(result.invitationId)
        // 표시용 값은 원인(초대)이 채우고 사람 이름은 담지 않는다(APP-1338)
        assertThat(notifications.first().dedupeKey).isEqualTo("WORKSPACE_INVITATION:${result.invitationId}")
        assertThat(notifications.first().payload).containsOnlyKeys(
            "invitationId",
            "workspaceId",
            "workspaceName",
            "inviterUserId",
        )
        assertThat(notifications.first().payload).containsEntry("workspaceId", f.workspaceId)
    }

    @Test
    fun `알림 저장이 실패하면 초대도 남지 않는다`() {
        val f = fixture()

        withFailingInsert("notifications") {
            assertThatThrownBy { createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com")) }
                .isInstanceOf(Exception::class.java)
        }

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM workspace_invitations", Int::class.java)).isZero()
        assertThat(notificationJpaRepository.findAll()).isEmpty()
    }

    @Test
    fun `초대 저장이 실패하면 알림도 남지 않는다`() {
        val f = fixture()

        withFailingInsert("workspace_invitations") {
            assertThatThrownBy { createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com")) }
                .isInstanceOf(Exception::class.java)
        }

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM workspace_invitations", Int::class.java)).isZero()
        assertThat(notificationJpaRepository.findAll()).isEmpty()
    }

    /** 대상 테이블 INSERT 가 항상 실패하게 트리거를 걸었다가 거둔다. 한 트랜잭션 롤백만 보려는 시험용이다. */
    private fun withFailingInsert(table: String, block: () -> Unit) {
        jdbcTemplate.execute(
            "CREATE OR REPLACE FUNCTION fail_insert() RETURNS trigger AS " +
                "\$\$ BEGIN RAISE EXCEPTION 'insert 거부'; END \$\$ LANGUAGE plpgsql",
        )
        jdbcTemplate.execute(
            "CREATE TRIGGER fail_insert_trg BEFORE INSERT ON $table FOR EACH ROW EXECUTE FUNCTION fail_insert()",
        )
        try {
            block()
        } finally {
            jdbcTemplate.execute("DROP TRIGGER fail_insert_trg ON $table")
            jdbcTemplate.execute("DROP FUNCTION fail_insert()")
        }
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
        val mixedId = requireNotNull(fixtures.user("혼합케이스", "Mixed@HeyMoa.com").id)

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
    fun `초대를 저장하면 발송 의도가 같은 트랜잭션에 남고 메일은 아직 안 나간다`() {
        val f = fixture()

        createWorkspaceInvitationService(f.command(email = "stranger@heymoa.com"))

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE status = 'PENDING'",
                Int::class.java,
            ),
        ).isEqualTo(1)
        assertThat(recordingSender.lastEmail).isNull()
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
        workspaceMemberStore.save(WorkspaceMember.create(f.workspaceId, f.inviteeId, WorkspaceMemberRole.MEMBER))

        assertThatThrownBy { createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com")) }
            .isInstanceOf(AlreadyWorkspaceMemberException::class.java)
        assertThat(recordingSender.lastEmail).isNull()
    }

    @Test
    fun `이미 멤버인 사용자는 초대할 수 없다`() {
        val f = fixture()
        workspaceMemberStore.save(WorkspaceMember.create(f.workspaceId, f.inviteeId, WorkspaceMemberRole.MEMBER))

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

    /**
     * **진짜로 둘을 동시에 태운다.** 목으로 `findPendingForUpdate` 를 null 로 만들면 경합을
     * 흉내 내는 것이라, 정작 「부분 유니크 인덱스가 실제로 막는가」를 안 본다.
     */
    @Test
    fun `동시 생성 경합이 유니크 제약에 걸리면 중복 초대 예외로 변환한다`() {
        val f = fixture()
        val invite = { createWorkspaceInvitationService(f.command(email = "invitee@heymoa.com")) }

        // 잠글 PENDING 행이 아직 없어 둘 다 검사를 통과한다. 막는 것은 인덱스뿐이다.
        val results = runConcurrently(invite, invite)

        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat(results.first { it.isFailure }.exceptionOrNull())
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

    @Test
    fun `같은 주소에 취소하고 다시 초대하기를 되풀이하면 상한에서 막고 메일을 더 쌓지 않는다`() {
        // 부분 유니크 인덱스는 동시에 PENDING 두 개만 막는다 — 취소하면 다시 만들 수 있어 매번 새 메일이 나갔다
        val f = fixture()
        repeat(rateLimit.perInviterInvitee) {
            cancel(createWorkspaceInvitationService(f.command(email = "loop@heymoa.com")).invitationId)
        }

        assertThatThrownBy { createWorkspaceInvitationService(f.command(email = "loop@heymoa.com")) }
            .isInstanceOf(InvitationRateLimitedException::class.java)
        assertThat(pendingOutboxCount()).isEqualTo(rateLimit.perInviterInvitee)
    }

    @Test
    fun `남이 같은 주소에 취소를 되풀이해도 그 주소를 초대하는 다른 사람은 막히지 않는다`() {
        // 주소 하나의 전체 상한만 좁게 두면, 아무나 워크스페이스를 만들어 취소 몇 번으로 그 사람의 진짜 팀을 막는다
        val other = newAdmin()
        repeat(rateLimit.perInviterInvitee) {
            cancel(createWorkspaceInvitationService(other.invite("victim@heymoa.com")).invitationId)
        }

        val result = createWorkspaceInvitationService(newAdmin().invite("victim@heymoa.com"))

        assertThat(result.status).isEqualTo(WorkspaceInvitationStatus.PENDING)
    }

    @Test
    fun `한 사람이 하루 상한보다 많이 초대하면 막는다`() {
        val f = fixture()
        repeat(rateLimit.perInviter) { createWorkspaceInvitationService(f.command(email = "bulk$it@heymoa.com")) }

        assertThatThrownBy { createWorkspaceInvitationService(f.command(email = "one-more@heymoa.com")) }
            .isInstanceOf(InvitationRateLimitedException::class.java)
    }

    @Test
    fun `한 주소가 받는 초대는 워크스페이스와 초대자를 바꿔도 합산해 넉넉한 상한에서 막는다`() {
        // 계정을 여럿 만들어 한 사람에게 몰아 보내는 것을 막는다. 대소문자만 바꿔도 같은 주소다
        repeat(rateLimit.perInvitee) { createWorkspaceInvitationService(newAdmin().invite("target@heymoa.com")) }

        assertThatThrownBy { createWorkspaceInvitationService(newAdmin().invite("Target@HeyMoa.com")) }
            .isInstanceOf(InvitationRateLimitedException::class.java)
    }

    @Test
    fun `창보다 오래된 초대는 세지 않는다`() {
        val f = fixture()
        repeat(rateLimit.perInviterInvitee) {
            val invitationId = createWorkspaceInvitationService(f.command(email = "old@heymoa.com")).invitationId
            cancel(invitationId)
            age(invitationId, rateLimit.window.plusMinutes(1))
        }

        val result = createWorkspaceInvitationService(f.command(email = "old@heymoa.com"))

        assertThat(result.status).isEqualTo(WorkspaceInvitationStatus.PENDING)
    }

    // 피초대자 이메일은 `command(email = ...)`가 그 값으로 사용자를 찾으므로 기본값(UUID)에 맡길 수 없다.
    private fun fixture(inviterRole: WorkspaceMemberRole = WorkspaceMemberRole.ADMIN): Fixture {
        val workspace = fixtures.workspace()
        val inviterId = requireNotNull(fixtures.addMember(workspace, "초대자", inviterRole).id)
        val inviteeId = requireNotNull(fixtures.user("피초대자", "invitee@heymoa.com").id)
        return Fixture(workspace, inviterId, inviteeId)
    }

    private fun awaitSentEmail(): InvitationEmail {
        outboxDrain()
        return requireNotNull(recordingSender.lastEmail) { "발송 핸들러가 호출되지 않았습니다" }
    }

    /** 새 워크스페이스와 그 ADMIN 하나. 상한 검사는 미가입 주소로 보내므로 피초대자 유저를 만들지 않는다. */
    private fun newAdmin(): Admin {
        val workspace = fixtures.workspace()
        return Admin(
            requireNotNull(workspace.id),
            requireNotNull(fixtures.addMember(workspace, "초대자", WorkspaceMemberRole.ADMIN).id),
        )
    }

    private data class Admin(val workspaceId: String, val userId: String) {
        fun invite(email: String) = CreateWorkspaceInvitationCommand(
            workspaceId = workspaceId,
            inviterUserId = userId,
            email = email,
            role = WorkspaceMemberRole.MEMBER,
        )
    }

    private fun cancel(invitationId: String) {
        requireNotNull(workspaceInvitationRepository.findById(invitationId)).also {
            it.cancel()
            workspaceInvitationRepository.save(it)
        }
    }

    private fun age(invitationId: String, by: Duration) {
        jdbcTemplate.update(
            "UPDATE workspace_invitations SET created_at = created_at - make_interval(secs => ?) WHERE id = ?",
            by.seconds.toDouble(),
            invitationId,
        )
    }

    private fun pendingOutboxCount(): Int = requireNotNull(
        jdbcTemplate.queryForObject("SELECT count(*) FROM outbox_events WHERE status = 'PENDING'", Int::class.java),
    )

    private fun forceExpire(invitationId: String) {
        jdbcTemplate.update(
            "UPDATE workspace_invitations SET expires_at = now() - interval '1 hour' WHERE id = ?",
            invitationId,
        )
    }

    private data class Fixture(val workspace: Workspace, val inviterId: String, val inviteeId: String) {
        val workspaceId: String get() = requireNotNull(workspace.id)

        fun command(email: String, role: WorkspaceMemberRole = WorkspaceMemberRole.MEMBER) =
            CreateWorkspaceInvitationCommand(
                workspaceId = workspaceId,
                inviterUserId = inviterId,
                email = email,
                role = role,
            )
    }
}
