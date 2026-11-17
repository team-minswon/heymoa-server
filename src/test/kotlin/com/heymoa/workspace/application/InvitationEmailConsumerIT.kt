package com.heymoa.workspace.application

import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.LogCapture
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class InvitationEmailConsumerIT(
    private val createWorkspaceInvitationService: CreateWorkspaceInvitationService,
    private val cancelWorkspaceInvitationService: CancelWorkspaceInvitationService,
    private val invitationEmailConsumer: InvitationEmailConsumer,
    private val recordingSender: RecordingInvitationEmailSender,
    private val invitationTokenCodec: InvitationTokenCodec,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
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

        assertThat(recordingSender.lastEmail).isNull()
        assertThat(tokenDigest(invited.invitationId)).isEqualTo(invitationTokenCodec.digest(firstToken))
    }

    @Test
    fun `보내면 email_sent_at 이 남는다`() {
        val invited = invite()

        invitationEmailConsumer.consume(envelope(invited.invitationId))

        assertThat(emailSentAt(invited.invitationId)).isNotNull()
    }

    @Test
    fun `보내면 초대 id 로 완료 줄을, 안 보내면 사유를 남기고 받는 주소는 남기지 않는다`() {
        val sent = invite()
        val cancelled = invite()
        cancelWorkspaceInvitationService(cancelled.workspaceId, cancelled.invitationId, cancelled.inviterId)

        LogCapture(InvitationEmailConsumer::class).use { logs ->
            invitationEmailConsumer.consume(envelope(sent.invitationId))
            invitationEmailConsumer.consume(envelope(cancelled.invitationId))

            assertThat(logs.lines("초대 이메일 발송 완료")).containsExactly(
                "초대 이메일 발송 완료: invitationId=${sent.invitationId}, workspaceId=${sent.workspaceId}",
            )
            assertThat(logs.lines("초대 이메일 발송 건너뜀").single())
                .contains("invitationId=${cancelled.invitationId}", "reason=not_pending")
            assertThat(logs.lines("초대 이메일 발송 완료") + logs.lines("초대 이메일 발송 건너뜀"))
                .noneMatch { it.contains(INVITEE_EMAIL) }
        }
    }

    @Test
    fun `발송이 실패하면 digest 도 email_sent_at 도 안 남아 다음 배달이 다시 보낸다`() {
        val invited = invite()
        val digestBefore = tokenDigest(invited.invitationId)
        recordingSender.failNextSend(IllegalStateException("SES 불가"))

        assertThatThrownBy { invitationEmailConsumer.consume(envelope(invited.invitationId)) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(emailSentAt(invited.invitationId)).isNull()
        assertThat(tokenDigest(invited.invitationId)).isEqualTo(digestBefore)

        invitationEmailConsumer.consume(envelope(invited.invitationId))

        assertThat(recordingSender.lastEmail).isNotNull()
        assertThat(emailSentAt(invited.invitationId)).isNotNull()
    }

    @Test
    fun `SES 가 거절하면 소비자는 실패 줄을 남기지 않고 다시 던진다`() {
        val invited = invite()
        recordingSender.failNextSend(EmailRejectedException("MessageRejected", false, 400, "req-1"))

        LogCapture(InvitationEmailConsumer::class).use { logs ->
            assertThatThrownBy { invitationEmailConsumer.consume(envelope(invited.invitationId)) }
                .isInstanceOf(EmailRejectedException::class.java)

            assertThat(logs.lines("초대 이메일 발송 거절") + logs.lines("초대 이메일 발송 실패")).isEmpty()
        }
        assertThat(emailSentAt(invited.invitationId)).isNull()
    }

    @Test
    fun `받는 주소 탓으로 SES 가 거절하면 실패로 세고 다시 던지지 않는다`() {
        val invited = invite()
        recordingSender.failNextSend(EmailRejectedException("BadRequest", true, 400, "req-1"))

        MeterCapture().use { meters ->
            invitationEmailConsumer.consume(envelope(invited.invitationId))

            assertThat(meters.counter("mail.send", "kind", "INVITATION", "outcome", "failed")).isEqualTo(1.0)
        }
        assertThat(emailSentAt(invited.invitationId)).isNull()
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
                email = INVITEE_EMAIL,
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

    private companion object {
        const val INVITEE_EMAIL = "invitee@heymoa.com"
    }
}
