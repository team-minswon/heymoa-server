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
