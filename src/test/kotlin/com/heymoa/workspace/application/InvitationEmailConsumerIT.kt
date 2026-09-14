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
 * 큐에서 같은 봉투가 **두 번** 오는 것은 Standard 에서 정상이다. 그때 무엇이 지켜지는지를 본다.
 *
 * 발송 경로 자체(취소·만료·실패 재시도)는 [InvitationEmailDispatcherIT] 가 이미 본다 --
 * 여기는 **소비자가 두 번 불릴 때만** 생기는 물음이다.
 */
class InvitationEmailConsumerIT(
    private val createWorkspaceInvitationService: CreateWorkspaceInvitationService,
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
    fun `같은 봉투를 두 번 소비해도 메일이 한 통이고 첫 링크가 산다`() {
        val invitationId = invite()

        invitationEmailConsumer.consume(envelope(invitationId))
        val firstToken = requireNotNull(recordingSender.lastEmail).acceptUrl.substringAfter("token=")
        recordingSender.reset()

        invitationEmailConsumer.consume(envelope(invitationId))

        // 두 번째는 아무것도 안 한다 -- 보내지도, 토큰을 갈지도 않는다
        assertThat(recordingSender.lastEmail).isNull()
        assertThat(tokenDigest(invitationId)).isEqualTo(invitationTokenCodec.digest(firstToken))
    }

    @Test
    fun `보내면 email_sent_at 이 남는다`() {
        val invitationId = invite()

        invitationEmailConsumer.consume(envelope(invitationId))

        assertThat(emailSentAt(invitationId)).isNotNull()
    }

    /**
     * SES 가 접수하고 응답만 늦으면 메일은 이미 도착해 있다. 그때 실패한 시도가 digest 를
     * 갈아 두면 **도착한 링크까지 죽는다.**
     */
    @Test
    fun `발송이 실패하면 digest 도 email_sent_at 도 안 남아 다음 배달이 다시 보낸다`() {
        val invitationId = invite()
        val digestBefore = tokenDigest(invitationId)
        every { sendInvitationEmailHandler.send(any()) } throws IllegalStateException("SES 불가")

        assertThatThrownBy { invitationEmailConsumer.consume(envelope(invitationId)) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(emailSentAt(invitationId)).isNull()
        assertThat(tokenDigest(invitationId)).isEqualTo(digestBefore)

        // 재배달 -- 이번엔 나간다
        every { sendInvitationEmailHandler.send(any()) } answers { callOriginal() }
        invitationEmailConsumer.consume(envelope(invitationId))

        assertThat(recordingSender.lastEmail).isNotNull()
        assertThat(emailSentAt(invitationId)).isNotNull()
    }

    private fun invite(): String {
        val workspace = fixtures.workspace()
        val workspaceId = requireNotNull(workspace.id)
        val inviterId = requireNotNull(fixtures.addMember(workspace, "초대자", WorkspaceMemberRole.ADMIN).id)
        return createWorkspaceInvitationService(
            CreateWorkspaceInvitationCommand(
                workspaceId = workspaceId,
                inviterUserId = inviterId,
                email = "invitee@heymoa.com",
                role = WorkspaceMemberRole.MEMBER,
            ),
        ).invitationId
    }

    private fun envelope(invitationId: String) = OutboxMessage(
        eventId = 1,
        eventType = WorkspaceOutboxEvent.MEMBER_INVITED.name,
        aggregateId = invitationId,
        payload = mapOf("invitationId" to invitationId),
    )

    private fun tokenDigest(invitationId: String) = jdbcTemplate.queryForObject(
        "SELECT token_digest FROM workspace_invitations WHERE id = ?",
        String::class.java,
        invitationId,
    )

    private fun emailSentAt(invitationId: String) = jdbcTemplate.queryForObject(
        "SELECT email_sent_at FROM workspace_invitations WHERE id = ?",
        java.sql.Timestamp::class.java,
        invitationId,
    )
}
