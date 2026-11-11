package com.heymoa.note.application

import com.heymoa.note.application.dto.SendNoteShareMailCommand
import com.heymoa.note.application.exception.NoteShareMailFileTooLargeException
import com.heymoa.note.application.exception.NoteShareMailInvalidRecipientException
import com.heymoa.note.application.exception.NoteShareMailMessageTooLongException
import com.heymoa.note.application.exception.NoteShareMailNotPdfException
import com.heymoa.note.application.exception.NoteShareMailRateLimitedException
import com.heymoa.note.application.exception.NoteShareMailTooManyRecipientsException
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.note.domain.NoteShareMail
import com.heymoa.note.domain.NoteShareMailRecipient
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.security.MessageDigest
import java.time.Clock
import java.util.HexFormat
import java.util.UUID

/**
 * 사용자가 web 에서 만든 회의록 PDF 를 받아 공유 메일로 접수합니다. 노트를 열람할 수 있는 워크스페이스 멤버만 보낼 수 있고, 받는
 * 사람은 주소로 받아 워크스페이스 밖도 됩니다. 그래서 수신자 수·파일 크기·보낸 사람의 시간당 횟수를 함께 막습니다(값은
 * [NoteShareMail]). 횟수는 업로드 전에 [NoteShareMailRateLimitPort] 로 셉니다.
 *
 * PDF 는 트랜잭션 **밖에서** 먼저 올립니다. 10MB 를 올리는 동안 DB 연결을 쥐지 않기 위해서입니다. 올린 뒤 저장이 실패하면 파일을 회수하고, 회수가 실패하면 별도 outbox로 재시도합니다. 메일 행·수신자·outbox 이벤트는 한 트랜잭션이라 접수가 커밋되면 발송
 * 의도도 같이 커밋됩니다.
 */
@Service
class SendNoteShareMailService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteShareMailRepository: NoteShareMailRepository,
    private val pdfStore: NoteShareMailPdfStore,
    private val rateLimit: NoteShareMailRateLimitPort,
    private val outboxEventRepository: OutboxEventRepository,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(command: SendNoteShareMailCommand): String {
        // 권한을 먼저 봅니다. 열람할 수 없는 노트에 입력 오류를 먼저 돌려주면 노트가 있다는 사실이 샙니다
        val (note, project) = noteAccessHandler.requireNoteWithProject(command.userId, command.noteId)
        val recipients = validRecipients(command.recipients)
        val message = validMessage(command.message)
        validateFile(command.file)
        if (!rateLimit.trySend(command.userId, NoteShareMail.MAX_SENDS_PER_WINDOW, NoteShareMail.SEND_WINDOW)) {
            throw NoteShareMailRateLimitedException()
        }

        val sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(command.file))
        val objectKey = "${NoteShareMail.OBJECT_KEY_PREFIX}${command.noteId}/${UUID.randomUUID()}.pdf"
        pdfStore.put(objectKey, command.file)

        val mailId = try {
            requireNotNull(
                transactionTemplate.execute {
                    noteAccessHandler.requireNoteMemberForUpdate(command.userId, command.noteId)
                    val mail = noteShareMailRepository.save(
                        NoteShareMail.create(
                            noteId = command.noteId,
                            workspaceId = project.workspaceId,
                            requestedBy = command.userId,
                            noteTitle = note.title,
                            meetingAt = note.displayStartedAt ?: requireNotNull(note.createdAt),
                            objectKey = objectKey,
                            fileSha256 = sha256,
                            recipientCount = recipients.size,
                            includes = command.includes,
                            message = message,
                        ),
                    )
                    val mailId = requireNotNull(mail.id) { "저장된 메일 ID가 없습니다." }
                    noteShareMailRepository.saveRecipients(recipients.map { NoteShareMailRecipient.of(mailId, it) })
                    outboxEventRepository.save(
                        OutboxEvent.of(
                            eventType = NoteOutboxEvent.NOTE_SHARE_MAIL_REQUESTED.name,
                            groupKey = command.noteId,
                            aggregateId = mailId,
                            // 소비자는 aggregateId 만 읽습니다. 주소·메시지·파일은 큐에 싣지 않습니다
                            payload = emptyMap(),
                            now = clock.instant(),
                        ),
                    )
                    mailId
                },
            )
        } catch (failure: Exception) {
            try {
                pdfStore.delete(objectKey)
            } catch (cleanupFailure: Exception) {
                transactionTemplate.executeWithoutResult {
                    outboxEventRepository.save(
                        OutboxEvent.of(
                            eventType = NoteOutboxEvent.NOTE_SHARE_PDF_PURGE.name,
                            aggregateId = command.noteId,
                            payload = mapOf("objectKey" to objectKey),
                            now = clock.instant(),
                        ),
                    )
                }
            }
            throw failure
        }
        log.info(
            "회의록 공유 메일 접수 완료: userId={}, noteId={}, mailId={}, recipientCount={}, fileBytes={}, include={}",
            command.userId,
            command.noteId,
            mailId,
            recipients.size,
            command.file.size,
            command.includes.sorted(),
        )
        return mailId
    }

    private fun validRecipients(raw: List<String>): List<String> {
        val recipients = NoteShareMail.distinctRecipients(raw)
        if (recipients.isEmpty() || !recipients.all(NoteShareMail::isValidEmail)) {
            throw NoteShareMailInvalidRecipientException()
        }
        if (recipients.size > NoteShareMail.MAX_RECIPIENTS) throw NoteShareMailTooManyRecipientsException()
        return recipients
    }

    /** 공백뿐인 메시지는 없는 것으로 봅니다. */
    private fun validMessage(raw: String?): String? {
        val message = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (message.length > NoteShareMail.MAX_MESSAGE_LENGTH) throw NoteShareMailMessageTooLongException()
        return message
    }

    private fun validateFile(file: ByteArray) {
        if (file.size > NoteShareMail.MAX_FILE_BYTES) throw NoteShareMailFileTooLargeException()
        if (!NoteShareMail.isPdf(file)) throw NoteShareMailNotPdfException()
    }
}
