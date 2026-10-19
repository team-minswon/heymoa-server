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

/**
 * 에이전트가 요청자 이름으로 회의 결과 메일을 접수합니다. 받는 사람은 **워크스페이스 멤버만**이고 주소는 받지 않습니다 —
 * 보낼 때 소비자가 userId 로 찾습니다. 하나라도 어긋나면 아무것도 저장하지 않습니다.
 *
 * 메일 행과 outbox 이벤트는 같은 트랜잭션입니다. 접수가 커밋되면 발송 의도도 같이 커밋됩니다.
 */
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
                // 소비자는 aggregateId 만 읽습니다. 본문·수신자는 큐에 싣지 않습니다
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

    /** 받는 사람 상한은 DTO 가 막습니다. 여기서 넘으면 내부 호출자 버그라 500 으로 끝냅니다. */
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

    /** 게스트 참석자는 계정이 없어 userId 가 없습니다 — 주소가 없으므로 자연히 빠집니다. */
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

    /**
     * ponytail: 검사와 저장 사이에 잠금이 없어 동시에 들어온 요청 몇 개는 상한을 넘을 수 있습니다. 상한은 남용을 막는 둑이지
     * 정확한 쿼터가 아닙니다(초대 상한과 같습니다) — 정확해야 하면 요청자별 advisory lock 을 겁니다
     */
    private fun requireWithinRateLimit(userId: String) {
        val sent = noteResultMailRepository.countByRequestedBySince(userId, clock.instant().minus(rateLimit.window))
        if (sent < rateLimit.perRequester) return
        log.warn("회의 결과 메일 상한 거절: userId={}, count={}", userId, sent)
        throw NoteResultMailRateLimitedException()
    }
}
