package com.heymoa.workspace.application

import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import com.ninjasquad.springmockk.SpykBean
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

/**
 * 봉투 하나가 메일 한 통이 되기까지의 불변식을 본다 -- 발송 직전에 토큰을 다시 발급하는가,
 * 밀린 사이 **죽은 초대**의 링크를 안 보내는가, 같은 봉투가 두 번 와도 한 통인가.
 *
 * 발행부터 수신까지 한 바퀴는 `InvitationEmailAcceptanceTest` 가 본다.
 */
class InvitationEmailConsumerIT(
    private val createWorkspaceInvitationService: CreateWorkspaceInvitationService,
    private val cancelWorkspaceInvitationService: CancelWorkspaceInvitationService,
    private val invitationEmailConsumer: InvitationEmailConsumer,
    private val recordingSender: RecordingInvitationEmailSender,
    private val invitationTokenCodec: InvitationTokenCodec,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @SpykBean
    private lateinit var sendInvitationEmailHandler: SendInvitationEmailHandler

    @BeforeEach
    fun reset() = recordingSender.reset()

    @Test
    fun `발송 직전에 토큰을 다시 발급하고 그 링크가 DB 의 digest 와 맞는다`() {
        val invited = invite()
        val digestAtCreation = tokenDigest(invited.invitationId)

        invitationEmailConsumer.consume(envelope(invited.invitationId))

        val sentToken = requireNotNull(recordingSender.lastEmail).acceptUrl.substringAfter("token=")
        assertThat(tokenDigest(invited.invitationId))
            .isEqualTo(invitationTokenCodec.digest(sentToken))
            .isNotEqualTo(digestAtCreation)
    }

    @Test
    fun `발송 전에 취소되면 링크를 안 보낸다`() {
        val invited = invite()
        cancelWorkspaceInvitationService(invited.workspaceId, invited.invitationId, invited.inviterId)

        invitationEmailConsumer.consume(envelope(invited.invitationId))

        assertThat(recordingSender.lastEmail).isNull()
    }

    /** 초대는 시간이 지났다고 스스로 EXPIRED 가 되지 않는다. 그래서 상태만 봐서는 부족하다. */
    @Test
    fun `유효기간을 넘겼으면 죽은 링크를 안 보낸다`() {
        val invited = invite()
        jdbcTemplate.update(
            "UPDATE workspace_invitations SET expires_at = now() - interval '1 hour' WHERE id = ?",
            invited.invitationId,
        )

        invitationEmailConsumer.consume(envelope(invited.invitationId))

        assertThat(recordingSender.lastEmail).isNull()
        assertThat(statusOf(invited.invitationId)).isEqualTo("PENDING")
    }

    @Test
    fun `같은 봉투를 두 번 소비해도 메일이 한 통이고 첫 링크가 산다`() {
        val invited = invite()

        invitationEmailConsumer.consume(envelope(invited.invitationId))
        val firstToken = requireNotNull(recordingSender.lastEmail).acceptUrl.substringAfter("token=")
        recordingSender.reset()

        invitationEmailConsumer.consume(envelope(invited.invitationId))

        // 두 번째는 아무것도 안 한다 -- 보내지도, 토큰을 갈지도 않는다
        assertThat(recordingSender.lastEmail).isNull()
        assertThat(tokenDigest(invited.invitationId)).isEqualTo(invitationTokenCodec.digest(firstToken))
    }

    @Test
    fun `보내면 email_sent_at 이 남는다`() {
        val invited = invite()

        invitationEmailConsumer.consume(envelope(invited.invitationId))

        assertThat(emailSentAt(invited.invitationId)).isNotNull()
    }

    /**
     * SES 가 접수하고 응답만 늦으면 메일은 이미 도착해 있다. 그때 실패한 시도가 digest 를
     * 갈아 두면 **도착한 링크까지 죽는다.**
     */
    @Test
    fun `발송이 실패하면 digest 도 email_sent_at 도 안 남아 다음 배달이 다시 보낸다`() {
        val invited = invite()
        val digestBefore = tokenDigest(invited.invitationId)
        every { sendInvitationEmailHandler.send(any()) } throws IllegalStateException("SES 불가")

        assertThatThrownBy { invitationEmailConsumer.consume(envelope(invited.invitationId)) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(emailSentAt(invited.invitationId)).isNull()
        assertThat(tokenDigest(invited.invitationId)).isEqualTo(digestBefore)

        every { sendInvitationEmailHandler.send(any()) } answers { callOriginal() }
        invitationEmailConsumer.consume(envelope(invited.invitationId))

        assertThat(recordingSender.lastEmail).isNotNull()
        assertThat(emailSentAt(invited.invitationId)).isNotNull()
    }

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

    private fun envelope(invitationId: String) = OutboxMessage(
        eventId = 1,
        eventType = WorkspaceOutboxEvent.MEMBER_INVITED.name,
        aggregateId = invitationId,
        payload = emptyMap(),
    )

    private fun tokenDigest(invitationId: String) = jdbcTemplate.queryForObject(
        "SELECT token_digest FROM workspace_invitations WHERE id = ?",
        String::class.java,
        invitationId,
    )

    private fun statusOf(invitationId: String) = jdbcTemplate.queryForObject(
        "SELECT status FROM workspace_invitations WHERE id = ?",
        String::class.java,
        invitationId,
    )

    private fun emailSentAt(invitationId: String) = jdbcTemplate.queryForObject(
        "SELECT email_sent_at FROM workspace_invitations WHERE id = ?",
        java.sql.Timestamp::class.java,
        invitationId,
    )
}
