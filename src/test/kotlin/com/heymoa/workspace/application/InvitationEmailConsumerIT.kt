package com.heymoa.workspace.application

import ch.qos.logback.classic.Level
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.LogCapture
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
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

    /** 운영에서 메일이 나갔는지·왜 안 나갔는지를 로그만으로 짚을 수 있어야 한다. 받는 주소는 남기지 않는다. */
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

    /**
     * SES 가 접수하고 응답만 늦으면 메일은 이미 도착해 있다. 그때 실패한 시도가 digest 를
     * 갈아 두면 **도착한 링크까지 죽는다.**
     */
    @Test
    fun `발송이 실패하면 digest 도 email_sent_at 도 안 남아 다음 배달이 다시 보낸다`() {
        val invited = invite()
        val digestBefore = tokenDigest(invited.invitationId)
        recordingSender.failNextSend(IllegalStateException("SES 불가"))

        assertThatThrownBy { invitationEmailConsumer.consume(envelope(invited.invitationId)) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(emailSentAt(invited.invitationId)).isNull()
        assertThat(tokenDigest(invited.invitationId)).isEqualTo(digestBefore)

        // 한 통짜리 실패라 여기서는 그냥 나간다 — 다음 배달이 다시 보낸다는 것이 요점이다
        invitationEmailConsumer.consume(envelope(invited.invitationId))

        assertThat(recordingSender.lastEmail).isNotNull()
        assertThat(emailSentAt(invited.invitationId)).isNotNull()
    }

    /**
     * SES 거절은 예상된 이상이라 WARN 에 구조 필드만 남긴다(APP-1360). 전에는 `else` 로 떨어져 ERROR 에 예외 객체를 넘겼고,
     * 그 cause 인 SES 원문에 받는 주소가 실렸다. 재배달 정책은 그대로다 — 다시 던져 큐가 재배달하고 상한을 넘기면 DLQ 로 간다.
     */
    @Test
    fun `SES 가 거절하면 WARN 에 구조 필드만 남기고 다시 던지며 어느 줄에도 받는 주소가 없다`() {
        val invited = invite()
        recordingSender.failNextSend(EmailRejectedException("MessageRejected", false, 400, "req-1"))

        LogCapture(InvitationEmailConsumer::class).use { logs ->
            assertThatThrownBy { invitationEmailConsumer.consume(envelope(invited.invitationId)) }
                .isInstanceOf(EmailRejectedException::class.java)

            assertThat(logs.lines("초대 이메일 발송 거절", Level.WARN).single()).isEqualTo(
                "초대 이메일 발송 거절: invitationId=${invited.invitationId}, exception=EmailRejectedException, " +
                    "statusCode=400, errorCode=MessageRejected, awsRequestId=req-1",
            )
            assertThat(logs.lines("초대 이메일 발송 실패")).isEmpty()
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
