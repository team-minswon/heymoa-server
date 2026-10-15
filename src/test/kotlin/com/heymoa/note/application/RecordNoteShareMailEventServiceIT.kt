package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteShareMailEventCommand
import com.heymoa.note.application.dto.SendNoteShareMailCommand
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.note.domain.NoteShareMailRecipient
import com.heymoa.note.domain.NoteShareMailRecipientStatus
import com.heymoa.note.presentation.consumer.NoteShareMailConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.InMemoryNoteShareMailPdfStore
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant

/** SES 이벤트가 수신자 상태를 앞으로만 옮기는가 — 태그로도 메시지 id 로도 찾고, 순서가 뒤바뀌어도 되돌아가지 않는가. */
class RecordNoteShareMailEventServiceIT(
    private val sendNoteShareMail: SendNoteShareMailService,
    private val consumer: NoteShareMailConsumer,
    private val recordEvent: RecordNoteShareMailEventService,
    private val recordingSender: RecordingInvitationEmailSender,
    private val noteShareMailRepository: NoteShareMailRepository,
    private val pdfStore: InMemoryNoteShareMailPdfStore,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() {
        recordingSender.reset()
        pdfStore.objects.clear()
    }

    @Test
    fun `태그의 수신자 id 로 찾아 전달됨으로 옮긴다`() {
        val recipient = sent()

        recordEvent(event(recipient.id, null, NoteShareMailRecipientStatus.DELIVERED))

        assertThat(reload(recipient).status).isEqualTo(NoteShareMailRecipientStatus.DELIVERED)
    }

    @Test
    fun `태그가 없으면 메시지 id 로 찾고 반송 사유를 남긴다`() {
        val recipient = sent()

        recordEvent(event(null, recipient.sesMessageId, NoteShareMailRecipientStatus.BOUNCED, "Permanent/General"))

        val reloaded = reload(recipient)
        assertThat(reloaded.status).isEqualTo(NoteShareMailRecipientStatus.BOUNCED)
        assertThat(reloaded.statusReason).isEqualTo("Permanent/General")
    }

    @Test
    fun `늦게 온 지연 이벤트는 전달을 되돌리지 못한다`() {
        val recipient = sent()
        recordEvent(event(recipient.id, null, NoteShareMailRecipientStatus.DELIVERED))

        recordEvent(event(recipient.id, null, NoteShareMailRecipientStatus.DELAYED, "MailboxFull"))

        assertThat(reload(recipient).status).isEqualTo(NoteShareMailRecipientStatus.DELIVERED)
    }

    @Test
    fun `접수 응답보다 이벤트가 먼저 와도 재배달은 그 수신자에게 다시 보내지 않는다`() {
        val mailId = queued()
        val recipient = noteShareMailRepository.findRecipients(mailId).single()

        recordEvent(event(recipient.id, "ses-early", NoteShareMailRecipientStatus.ACCEPTED))
        consumer.consume(envelope(mailId))

        assertThat(recordingSender.sent).isEmpty()
        assertThat(reload(recipient).sesMessageId).isEqualTo("ses-early")
    }

    @Test
    fun `모르는 수신자의 이벤트는 던지지 않고 무시한다`() {
        recordEvent(event("0K9GVJT2C4ZZZ", "unknown", NoteShareMailRecipientStatus.DELIVERED))
    }

    private fun queued(): String {
        val f = fixtures.memberWithNote()
        return sendNoteShareMail(
            SendNoteShareMailCommand(f.userId, f.noteId, PDF, listOf("partner@example.com"), null, emptySet()),
        )
    }

    private fun sent(): NoteShareMailRecipient {
        val mailId = queued()
        consumer.consume(envelope(mailId))
        return noteShareMailRepository.findRecipients(mailId).single()
    }

    private fun reload(recipient: NoteShareMailRecipient) =
        noteShareMailRepository.findRecipients(recipient.mailId).single { it.id == recipient.id }

    private fun event(
        recipientId: String?,
        messageId: String?,
        status: NoteShareMailRecipientStatus,
        reason: String? = null,
    ) = NoteShareMailEventCommand(recipientId, messageId, status, reason, Instant.now())

    private fun envelope(mailId: String) = OutboxMessage(
        eventId = 1,
        eventType = NoteOutboxEvent.NOTE_SHARE_MAIL_REQUESTED.name,
        aggregateId = mailId,
        payload = emptyMap(),
    )

    private companion object {
        val PDF = "%PDF-1.7\n".toByteArray()
    }
}
