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
import software.amazon.awssdk.awscore.exception.AwsServiceException

/**
 * 초대 저장과 발송이 갈린 뒤의 불변식을 본다.
 *
 * 갈랐기 때문에 새로 생긴 물음 셋 -- 발송 의도가 초대와 **같은 트랜잭션**에 남는가,
 * 발송이 밀린 사이 **죽은 초대**의 링크를 보내지 않는가, 발송이 실패해도 **다시 나가는가**.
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

    private fun statusOf(): String = jdbcTemplate.queryForObject(
        "SELECT status FROM outbox_events",
        String::class.java,
    )!!

    private fun awsRejection(statusCode: Int): AwsServiceException =
        AwsServiceException.builder().statusCode(statusCode).message("거절").build()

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
    fun `발송이 실패하면 시도만 오르고 다음에 다시 나간다`() {
        every { sendInvitationEmailHandler.send(any()) } throws IllegalStateException("SES 불가")
        invite()

        publishOutboxHandler.publishNext()

        assertThat(pendingCount()).isEqualTo(1)
        assertThat(
            jdbcTemplate.queryForObject("SELECT max(retry_count) FROM outbox_events", Int::class.java),
        ).isEqualTo(1)

        every { sendInvitationEmailHandler.send(any()) } answers { callOriginal() }
        // 실패가 다음 차례를 뒤로 민다. 검사가 그 시간을 기다리지 않게 앞당긴다
        jdbcTemplate.update("UPDATE outbox_events SET next_attempt_at = now() WHERE status = 'PENDING'")
        drainOutbox()

        assertThat(recordingSender.lastEmail).isNotNull()
        assertThat(pendingCount()).isZero()
    }

    /**
     * **SES 가 접수하고 응답만 늦으면 메일은 이미 도착해 있다.** 그때 다음 시도가 또
     * 재발급했다가 발송에 실패하면 도착한 링크까지 죽고, 상한을 다 쓰면 받은 메일이 전부
     * 무효가 된다. 실패한 시도는 digest 를 안 건드려야 한다.
     */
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

    /**
     * 미인증 identity·suppression·잘못된 주소는 AWS 가 4xx 로 거절한다. **같은 입력으로 다시
     * 보내도 같은 답**이라 상한까지 태울 값이 없다 -- 그 사이 뒤에 밀린 멀쩡한 메일이 기다린다.
     */
    @Test
    fun `AWS 가 4xx 로 거절하면 재시도하지 않고 한 번에 격리한다`() {
        every { sendInvitationEmailHandler.send(any()) } throws awsRejection(400)
        invite()

        publishOutboxHandler.publishNext()

        assertThat(statusOf()).isEqualTo("FAILED")
        assertThat(pendingCount()).isZero()
        assertThat(
            jdbcTemplate.queryForObject("SELECT max(retry_count) FROM outbox_events", Int::class.java),
        ).isEqualTo(1)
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

    @Test
    fun `스로틀은 4xx 여도 재시도한다`() {
        every { sendInvitationEmailHandler.send(any()) } throws awsRejection(429)
        invite()

        publishOutboxHandler.publishNext()

        assertThat(statusOf()).isEqualTo("PENDING")
    }
}
