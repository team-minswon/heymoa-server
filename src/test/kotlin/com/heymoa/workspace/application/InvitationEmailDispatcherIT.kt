package com.heymoa.workspace.application

import com.heymoa.outbox.application.PublishOutboxHandler
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.ninjasquad.springmockk.SpykBean
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

/**
 * 초대 저장과 발송이 갈린 뒤의 불변식을 본다 -- 발송 의도가 초대와 **같은 트랜잭션**에
 * 남는가, 발송이 밀린 사이 **죽은 초대**의 링크를 보내지 않는가.
 *
 * **아웃박스 재시도 횟수를 여기서 단언하지 않는다.** APP-590 뒤로 SES 실패는 아웃박스에
 * 안 닿는다 -- 발행은 `SendMessage` 까지이고 그 뒤 실패는 큐가 재배달로 든다. 테스트의
 * 페이크는 둘을 한 스레드에서 이으므로 그 경계를 흉내 내지 못한다.
 */
class InvitationEmailDispatcherIT(
    private val createWorkspaceInvitationService: CreateWorkspaceInvitationService,
    private val cancelWorkspaceInvitationService: CancelWorkspaceInvitationService,
    private val publishOutboxHandler: PublishOutboxHandler,
    private val recordingSender: RecordingInvitationEmailSender,
    private val invitationTokenCodec: InvitationTokenCodec,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @SpykBean
    private lateinit var sendInvitationEmailHandler: SendInvitationEmailHandler

    @BeforeEach
    fun reset() = recordingSender.reset()

    private data class Invited(val workspaceId: String, val invitationId: String, val inviterId: String)

    private fun invite(): Invited {
        val workspace = fixtures.workspace()
        val workspaceId = requireNotNull(workspace.id)
        val inviterId = requireNotNull(fixtures.addMember(workspace, "초대자", WorkspaceMemberRole.ADMIN).id)
        val result = createWorkspaceInvitationService(
            CreateWorkspaceInvitationCommand(
                workspaceId = workspaceId,
                inviterUserId = inviterId,
                email = "invitee@heymoa.com",
                role = WorkspaceMemberRole.MEMBER,
            ),
        )
        return Invited(workspaceId, result.invitationId, inviterId)
    }

    private fun drainOutbox() {
        repeat(100) { if (!publishOutboxHandler.publishNext()) return }
        throw AssertionError("아웃박스가 100건 안에 안 비었습니다")
    }

    private fun pendingCount(): Int = jdbcTemplate.queryForObject(
        "SELECT count(*) FROM outbox_events WHERE status = 'PENDING'",
        Int::class.java,
    )!!

    private fun tokenDigest(invitationId: String): String = jdbcTemplate.queryForObject(
        "SELECT token_digest FROM workspace_invitations WHERE id = ?",
        String::class.java,
        invitationId,
    )!!

    @Test
    fun `초대를 만들면 발송 의도가 같은 트랜잭션에 남는다`() {
        val (workspaceId, _, _) = invite()

        assertThat(pendingCount()).isEqualTo(1)
        assertThat(recordingSender.lastEmail).isNull()
        // 직렬화 단위(FIFO MessageGroupId)는 워크스페이스다. 처리 대상과 다른 값이다
        assertThat(
            jdbcTemplate.queryForObject("SELECT group_key FROM outbox_events", String::class.java),
        ).isEqualTo(workspaceId)
    }

    @Test
    fun `발송 시점에 토큰을 다시 발급하고 그 링크가 DB 의 digest 와 맞는다`() {
        val (_, invitationId, _) = invite()
        val digestAtCreation = tokenDigest(invitationId)

        drainOutbox()

        val email = requireNotNull(recordingSender.lastEmail)
        val sentToken = email.acceptUrl.substringAfter("token=")
        assertThat(tokenDigest(invitationId))
            .isEqualTo(invitationTokenCodec.digest(sentToken))
            .isNotEqualTo(digestAtCreation)
    }

    @Test
    fun `발송 전에 취소되면 링크를 안 보낸다`() {
        val (workspaceId, invitationId, inviterId) = invite()
        cancelWorkspaceInvitationService(workspaceId, invitationId, inviterId)

        drainOutbox()

        assertThat(recordingSender.lastEmail).isNull()
        assertThat(pendingCount()).isZero()
    }

    @Test
    fun `발송에 실패하면 앞서 나간 링크의 digest 를 안 건드린다`() {
        invite()
        drainOutbox()
        val deliveredDigest = tokenDigest(requireNotNull(recordingSender.lastEmail).invitationId)

        // 다시 보내야 하는 상황을 만든다 -- 같은 초대에 대한 발행이 한 번 더 돈다
        jdbcTemplate.update("UPDATE outbox_events SET status = 'PENDING', published_at = NULL, next_attempt_at = now()")
        every { sendInvitationEmailHandler.send(any()) } throws IllegalStateException("SES 불가")

        publishOutboxHandler.publishNext()

        assertThat(tokenDigest(requireNotNull(recordingSender.lastEmail).invitationId))
            .isEqualTo(deliveredDigest)
    }

    /** 초대는 시간이 지났다고 스스로 EXPIRED 가 되지 않는다. 그래서 상태만 봐서는 부족하다. */
    @Test
    fun `발송이 유효기간을 넘기면 죽은 링크를 안 보낸다`() {
        val (_, invitationId, _) = invite()
        jdbcTemplate.update(
            "UPDATE workspace_invitations SET expires_at = now() - interval '1 hour' WHERE id = ?",
            invitationId,
        )

        drainOutbox()

        assertThat(recordingSender.lastEmail).isNull()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM workspace_invitations WHERE id = ?",
                String::class.java,
                invitationId,
            ),
        ).isEqualTo("PENDING")
        assertThat(pendingCount()).isZero()
    }
}
