package com.heymoa.note.presentation.consumer

import com.heymoa.note.application.NoteShareEmail
import com.heymoa.note.application.NoteShareMailRepository
import com.heymoa.note.application.SendNoteShareMailService
import com.heymoa.note.application.dto.SendNoteShareMailCommand
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.note.domain.NoteShareMailRecipientStatus
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.domain.Language
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.InMemoryNoteShareMailPdfStore
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.log.StackLogCapture
import com.heymoa.support.metrics.MeterCapture
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

/** 봉투 하나가 수신자별 첨부 메일이 되기까지 — 중간에 실패해도, 같은 봉투를 또 받아도 이미 나간 주소에는 다시 안 나가는가. */
class NoteShareMailConsumerIT(
    private val sendNoteShareMail: SendNoteShareMailService,
    private val consumer: NoteShareMailConsumer,
    private val recordingSender: RecordingInvitationEmailSender,
    private val noteShareMailRepository: NoteShareMailRepository,
    private val pdfStore: InMemoryNoteShareMailPdfStore,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() {
        recordingSender.reset()
        pdfStore.objects.clear()
    }

    @Test
    fun `같은 봉투를 두 번 소비해도 sent_at 이 있는 수신자에게는 다시 안 나간다`() {
        val mailId = queued(fixtures.memberWithNote(), RECIPIENTS)

        consumer.consume(envelope(mailId))
        consumer.consume(envelope(mailId))

        assertThat(recordingSender.sent.map { it.to }).containsExactlyElementsOf(RECIPIENTS)
        assertThat(sentAtCount(mailId)).isEqualTo(2)
    }

    @Test
    fun `한 수신자가 실패해도 나머지는 나가고 재배달은 못 나간 수신자에게만 간다`() {
        val mailId = queued(fixtures.memberWithNote(), RECIPIENTS)
        recordingSender.failNextSend(IllegalStateException("SES 불가"))

        MeterCapture().use { meters ->
            assertThatThrownBy { consumer.consume(envelope(mailId)) }.isInstanceOf(IllegalStateException::class.java)

            assertThat(meters.counter("mail.send", "kind", "NOTE_SHARE", "outcome", "sent")).isEqualTo(1.0)
            assertThat(meters.counter("mail.send", "kind", "NOTE_SHARE", "outcome", "failed")).isEqualTo(1.0)
        }
        assertThat(recordingSender.sent.map { it.to }).containsExactly(RECIPIENTS[1])
        assertThat(sentAtCount(mailId)).isEqualTo(1)

        consumer.consume(envelope(mailId))

        assertThat(recordingSender.sent.map { it.to }).containsExactly(RECIPIENTS[1], RECIPIENTS[0])
        assertThat(sentAtCount(mailId)).isEqualTo(2)
    }

    @Test
    fun `SES 가 거절한 수신자는 실패로 끝나고 던지지 않으며 재배달에도 다시 안 나간다`() {
        val mailId = queued(fixtures.memberWithNote(), RECIPIENTS)
        recordingSender.failNextSend(EmailRejectedException("MessageRejected"))

        MeterCapture().use { meters ->
            consumer.consume(envelope(mailId))

            assertThat(meters.counter("mail.send", "kind", "NOTE_SHARE", "outcome", "failed")).isEqualTo(1.0)
        }
        consumer.consume(envelope(mailId))

        val recipients = noteShareMailRepository.findRecipients(mailId)
        assertThat(recipients.map { it.status })
            .containsExactly(NoteShareMailRecipientStatus.FAILED, NoteShareMailRecipientStatus.SENT)
        assertThat(recordingSender.sent.map { it.to }).containsExactly(RECIPIENTS[1])
    }

    @Test
    fun `PDF 를 서버가 지은 이름으로 붙이고 보낸 사람은 요청자 이름 회신은 요청자에게 간다`() {
        val f = fixtures.memberWithNote()
        val mailId = queued(f, listOf(RECIPIENTS[0]))

        consumer.consume(envelope(mailId))

        val email = recordingSender.sent.single() as NoteShareEmail
        val attachment = email.attachments.single()
        assertThat(attachment.content).isEqualTo(PDF)
        assertThat(attachment.contentType).isEqualTo("application/pdf")
        assertThat(attachment.fileName).startsWith("회의록_${f.note.title}_").endsWith(".pdf")
        assertThat(email.fromName).isEqualTo("${f.user.name} (HeyMoa)")
        assertThat(email.replyTo).isEqualTo(f.user.email)
        assertThat(email.subject).isEqualTo("[회의록] ${f.note.title}")
        assertThat(email.message).isEqualTo(MESSAGE)
    }

    @Test
    fun `한국어와 영어 수신자의 제목과 첨부 이름은 각자의 본문 언어를 따른다`() {
        val f = fixtures.memberWithNote()
        val english = fixtures.user(email = "english@example.com")
        jdbc.update("update users set language = 'en' where id = ?", english.id)
        val mailId = queued(f, listOf(english.email, RECIPIENTS[0]))
        consumer.consume(envelope(mailId))
        val sent = recordingSender.sent.map { it as NoteShareEmail }
        assertThat(sent[0].language).isEqualTo(Language.EN)
        assertThat(sent[0].subject).isEqualTo("[Meeting notes] ${f.note.title}")
        assertThat(sent[0].attachments.single().fileName).startsWith("Meeting_notes_")
        assertThat(sent[1].language).isEqualTo(Language.KO)
        assertThat(sent[1].subject).isEqualTo("[회의록] ${f.note.title}")
        assertThat(sent[1].attachments.single().fileName).startsWith("회의록_")
    }

    @Test
    fun `PDF 가 만료돼 없으면 보내지 않고 던지지도 않으며 남은 수신자를 실패로 끝낸다`() {
        val mailId = queued(fixtures.memberWithNote(), RECIPIENTS)
        pdfStore.objects.clear()

        consumer.consume(envelope(mailId))

        assertThat(recordingSender.sent).isEmpty()
        assertThat(sentAtCount(mailId)).isZero()
        assertThat(noteShareMailRepository.findRecipients(mailId).map { it.status })
            .containsOnly(NoteShareMailRecipientStatus.FAILED)
    }

    @Test
    fun `접수와 발송 로그에 수신자 주소와 메시지 원문이 없다`() {
        StackLogCapture(SendNoteShareMailService::class).use { service ->
            StackLogCapture(NoteShareMailConsumer::class).use { sending ->
                val mailId = queued(fixtures.memberWithNote(), RECIPIENTS)
                recordingSender.failNextSend(IllegalStateException("SES 불가"))
                runCatching { consumer.consume(envelope(mailId)) }

                val logs = service.rendered() + "\n" + sending.rendered()
                assertThat(logs).contains("회의록 공유 메일 접수 완료")
                // 발송 실패 줄은 sender 한 곳이 남긴다. 소비자는 세기만 한다 — 같은 실패가 여러 줄이 되지 않는다
                assertThat(logs).doesNotContain("회의록 공유 메일 발송 실패")
                RECIPIENTS.forEach { assertThat(logs).doesNotContain(it) }
                assertThat(logs).doesNotContain(MESSAGE)
            }
        }
    }

    private fun queued(f: MemberWithNote, recipients: List<String>): String =
        sendNoteShareMail(SendNoteShareMailCommand(f.userId, f.noteId, PDF, recipients, MESSAGE, emptySet()))

    private fun envelope(mailId: String) = OutboxMessage(
        eventId = 1,
        eventType = NoteOutboxEvent.NOTE_SHARE_MAIL_REQUESTED.name,
        aggregateId = mailId,
        payload = emptyMap(),
    )

    private fun sentAtCount(mailId: String) = noteShareMailRepository.findRecipients(mailId).count { it.sentAt != null }

    private companion object {
        val PDF = "%PDF-1.7\n".toByteArray()
        val RECIPIENTS = listOf("first@example.com", "second@example.org")
        const val MESSAGE = "지난 회의록 공유드립니다."
    }
}
