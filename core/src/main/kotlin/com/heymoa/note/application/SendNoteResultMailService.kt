package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResultMailAudience
import com.heymoa.note.application.dto.NoteResultMailResult
import com.heymoa.note.application.dto.SendNoteResultMailCommand
import com.heymoa.note.application.exception.NotWorkspaceMemberException
import com.heymoa.note.application.exception.NoteParticipantsConflictException
import com.heymoa.note.application.exception.NoteResultMailRateLimitedException
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.note.domain.NoteResultMail
import com.heymoa.note.domain.NoteResultMailRecipient
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.infra.NoteResultMailRateLimitProperties
import com.heymoa.workspace.application.WorkspaceMemberRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class SendNoteResultMailService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val noteResultMailRepository: NoteResultMailRepository,
    private val outboxEventRepository: OutboxEventRepository,
    private val rateLimit: NoteResultMailRateLimitProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: SendNoteResultMailCommand): NoteResultMailResult {
        val project = noteAccessHandler.requireNoteWithProjectForUpdate(command.userId, command.noteId).project
        requireWithinRateLimit(command.userId)
        val recipientUserIds = resolveRecipients(project.workspaceId, command)

        val mail = noteResultMailRepository.save(
            NoteResultMail.create(command.noteId, project.workspaceId, command.userId, command.subject, command.body),
        )
        val mailId = requireNotNull(mail.id) { "저장된 메일 ID가 없습니다." }
        noteResultMailRepository.saveRecipients(recipientUserIds.map { NoteResultMailRecipient.of(mailId, it) })
        outboxEventRepository.save(
            OutboxEvent.of(
                eventType = NoteOutboxEvent.NOTE_RESULT_MAIL_REQUESTED.name,
                groupKey = command.noteId,
                aggregateId = mailId,
                payload = emptyMap(),
                now = clock.instant(),
            ),
        )
        log.info(
            "회의 결과 메일 접수 완료: userId={}, noteId={}, mailId={}, recipientCount={}",
            command.userId,
            command.noteId,
            mailId,
            recipientUserIds.size,
        )
        return NoteResultMailResult(mailId, recipientUserIds)
    }

    private fun resolveRecipients(workspaceId: String, command: SendNoteResultMailCommand): List<String> {
        val recipients = when (val audience = command.audience) {
            is NoteResultMailAudience.Users -> usersAudience(workspaceId, command.noteId, audience)
            is NoteResultMailAudience.NoteParticipants -> participantsAudience(workspaceId, command.noteId, audience)
        }
        require(recipients.size <= NoteResultMail.MAX_RECIPIENTS) { "받는 사람이 상한을 넘었습니다: ${recipients.size}" }
        return recipients
    }

    private fun usersAudience(
        workspaceId: String,
        noteId: String,
        audience: NoteResultMailAudience.Users,
    ): List<String> {
        val ids = audience.userIds.distinct()
        if (workspaceMemberRepository.findMemberUserIds(workspaceId, ids).size == ids.size) return ids
        log.info("회의 결과 메일 거절: noteId={}, reason=not_workspace_member", noteId)
        throw NotWorkspaceMemberException()
    }

    private fun participantsAudience(
        workspaceId: String,
        noteId: String,
        audience: NoteResultMailAudience.NoteParticipants,
    ): List<String> {
        val participants = noteParticipantHandler.resolve(noteId).mapNotNull { it.userId }.distinct()
        val members = workspaceMemberRepository.findMemberUserIds(workspaceId, participants)
        val current = participants.filter { it in members }
        if (current.toSet() == audience.expectedUserIds.toSet()) return current
        log.info("회의 결과 메일 거절: noteId={}, reason=participants_changed", noteId)
        throw NoteParticipantsConflictException()
    }

    private fun requireWithinRateLimit(userId: String) {
        val sent = noteResultMailRepository.countByRequestedBySince(userId, clock.instant().minus(rateLimit.window))
        if (sent < rateLimit.perRequester) return
        log.warn("회의 결과 메일 상한 거절: userId={}, count={}", userId, sent)
        throw NoteResultMailRateLimitedException()
    }
}
