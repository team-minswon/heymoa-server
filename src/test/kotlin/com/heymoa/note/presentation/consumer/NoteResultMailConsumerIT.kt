package com.heymoa.note.presentation.consumer

import com.heymoa.note.application.NoteResultEmail
import com.heymoa.note.application.NoteResultMailRepository
import com.heymoa.note.application.SendNoteResultMailService
import com.heymoa.note.application.dto.NoteResultMailAudience
import com.heymoa.note.application.dto.SendNoteResultMailCommand
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.workspace.application.WorkspaceMemberRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class NoteResultMailConsumerIT(
    private val sendNoteResultMail: SendNoteResultMailService,
    private val consumer: NoteResultMailConsumer,
    private val recordingSender: RecordingInvitationEmailSender,
    private val noteResultMailRepository: NoteResultMailRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = recordingSender.reset()

    @Test
    fun `같은 봉투를 두 번 소비해도 sent_at 이 있는 수신자에게는 다시 안 나간다`() {
        val mailId = queued(recipientCount = 2)

        consumer.consume(envelope(mailId))
        consumer.consume(envelope(mailId))

        assertThat(recordingSender.sent).hasSize(2)
        assertThat(sentAtCount(mailId)).isEqualTo(2)
    }

    @Test
    fun `같은 봉투를 두 소비자가 동시에 처리해도 수신자마다 한 번만 나간다`() {
        val mailId = queued(recipientCount = 2)
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        recordingSender.beforeNextSend {
            holding.countDown()
            release.await(TIMEOUT.seconds, TimeUnit.SECONDS)
        }
        val pool = Executors.newFixedThreadPool(2)
        try {
            val first = pool.submit { consumer.consume(envelope(mailId)) }
            assertThat(holding.await(TIMEOUT.seconds, TimeUnit.SECONDS)).isTrue()
            val second = pool.submit { consumer.consume(envelope(mailId)) }
            await().atMost(TIMEOUT).until { (lockWaiters() ?: 0) > 0 }
            release.countDown()

            first.get(TIMEOUT.seconds, TimeUnit.SECONDS)
            second.get(TIMEOUT.seconds, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }

        assertThat(recordingSender.sent.map { it.to }).hasSize(2).doesNotHaveDuplicates()
        assertThat(sentAtCount(mailId)).isEqualTo(2)
    }

    @Test
    fun `한 수신자가 실패해도 나머지는 나가고 재배달은 못 나간 수신자에게만 간다`() {
        val mailId = queued(recipientCount = 2)
        recordingSender.failNextSend(IllegalStateException("SES 불가"))

        assertThatThrownBy { consumer.consume(envelope(mailId)) }.isInstanceOf(IllegalStateException::class.java)
        assertThat(recordingSender.sent).hasSize(1)
        assertThat(sentAtCount(mailId)).isEqualTo(1)

        consumer.consume(envelope(mailId))

        assertThat(recordingSender.sent).hasSize(2)
        assertThat(recordingSender.sent.map { it.to }.distinct()).hasSize(2)
        assertThat(sentAtCount(mailId)).isEqualTo(2)
    }

    @Test
    fun `메일 종류별로 발송 성공과 실패를 센다`() {
        val mailId = queued(recipientCount = 2)
        recordingSender.failNextSend(IllegalStateException("SES 불가"))
        MeterCapture().use { meters ->
            assertThatThrownBy { consumer.consume(envelope(mailId)) }.isInstanceOf(IllegalStateException::class.java)

            assertThat(meters.counter("mail.send", "kind", "NOTE_RESULT", "outcome", "sent")).isEqualTo(1.0)
            assertThat(meters.counter("mail.send", "kind", "NOTE_RESULT", "outcome", "failed")).isEqualTo(1.0)
        }
    }

    @Test
    fun `받는 주소 탓으로 SES 가 거절한 수신자는 실패로 세고 봉투를 다시 던지지 않는다`() {
        val mailId = queued(recipientCount = 2)
        recordingSender.failNextSend(EmailRejectedException("BadRequest", true, 400, "req-1"))

        MeterCapture().use { meters ->
            consumer.consume(envelope(mailId))

            assertThat(meters.counter("mail.send", "kind", "NOTE_RESULT", "outcome", "failed")).isEqualTo(1.0)
        }
        assertThat(recordingSender.sent).hasSize(1)
        assertThat(sentAtCount(mailId)).isEqualTo(1)
    }

    @Test
    fun `보내는 시점에 워크스페이스를 떠난 수신자에게는 보내지 않고 sent_at 도 찍지 않는다`() {
        val f = fixtures.memberWithNote()
        val stays = requireNotNull(fixtures.addMember(f.workspace, "남는이").id)
        val leaves = requireNotNull(fixtures.addMember(f.workspace, "떠난이").id)
        val mailId = sendNoteResultMail(command(f, listOf(stays, leaves))).mailId
        workspaceMemberRepository.delete(
            requireNotNull(workspaceMemberRepository.findByWorkspaceIdAndUserId(f.workspaceId, leaves)),
        )

        consumer.consume(envelope(mailId))

        assertThat(recordingSender.sent).hasSize(1)
        assertThat(sentAtCount(mailId)).isEqualTo(1)
    }

    @Test
    fun `수신자 주소는 userId 로 찾고 회신은 요청자에게 간다`() {
        val f = fixtures.memberWithNote()
        val recipient = fixtures.addMember(f.workspace, "받는이")
        val mailId = sendNoteResultMail(command(f, listOf(requireNotNull(recipient.id)))).mailId

        consumer.consume(envelope(mailId))

        val email = recordingSender.sent.single() as NoteResultEmail
        assertThat(email.to).isEqualTo(recipient.email)
        assertThat(email.replyTo).isEqualTo(f.user.email)
        assertThat(email.noteUrl).endsWith("/w/${f.workspaceId}/notes/${f.noteId}")
    }

    private fun queued(recipientCount: Int): String {
        val f = fixtures.memberWithNote()
        val ids = List(recipientCount) { requireNotNull(fixtures.addMember(f.workspace, "받는이$it").id) }
        return sendNoteResultMail(command(f, ids)).mailId
    }

    private fun command(f: MemberWithNote, userIds: List<String>) = SendNoteResultMailCommand(
        f.userId,
        f.noteId,
        NoteResultMailAudience.Users(userIds),
        "회의 결과",
        "결정 사항을 공유합니다.",
    )

    private fun envelope(mailId: String) = OutboxMessage(
        eventId = 1,
        eventType = NoteOutboxEvent.NOTE_RESULT_MAIL_REQUESTED.name,
        aggregateId = mailId,
        payload = emptyMap(),
    )

    private fun lockWaiters() = jdbcTemplate.queryForObject(
        "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'",
        Int::class.java,
    )

    private fun sentAtCount(mailId: String) = noteResultMailRepository.findRecipients(mailId).count {
        it.sentAt != null
    }

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(10)
    }
}
