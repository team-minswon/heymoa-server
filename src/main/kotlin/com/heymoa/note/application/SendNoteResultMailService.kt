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
import com.heymoa.note.infra.NoteResultMailRateLimitProperties
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.workspace.application.WorkspaceMemberRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 에이전트가 요청자 이름으로 회의 결과 메일을 접수한다. 받는 사람은 **워크스페이스 멤버만**이고 주소는 받지 않는다 --
 * 보낼 때 소비자가 userId 로 찾는다. 하나라도 어긋나면 아무것도 저장하지 않는다.
 *
 * 메일 행과 outbox 이벤트는 같은 트랜잭션이다. 접수가 커밋되면 발송 의도도 같이 커밋된다.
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
        val project = noteAccessHandler.requireNoteWithProject(command.userId, command.noteId).project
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
                // 소비자는 aggregateId 만 읽는다. 본문·수신자는 큐에 싣지 않는다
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
        fun isMember(userId: String) = workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId) != null
        return when (val audience = command.audience) {
            is NoteResultMailAudience.Users -> audience.userIds.distinct().also { ids ->
                if (!ids.all(::isMember)) {
                    log.info("회의 결과 메일 거절: noteId={}, reason=not_workspace_member", command.noteId)
                    throw NotWorkspaceMemberException()
                }
            }

            // 게스트 참석자는 계정이 없어 userId 가 없다 -- 주소가 없으므로 자연히 빠진다
            is NoteResultMailAudience.NoteParticipants -> {
                val current = noteParticipantHandler.resolve(command.noteId).mapNotNull { it.userId }
                    .filter(::isMember).distinct()
                if (current.toSet() != audience.expectedUserIds.toSet()) {
                    log.info("회의 결과 메일 거절: noteId={}, reason=participants_changed", command.noteId)
                    throw NoteParticipantsConflictException()
                }
                current
            }
        }
    }

    /**
     * ponytail: 검사와 저장 사이에 잠금이 없어 동시에 들어온 요청 몇 개는 상한을 넘을 수 있다. 상한은 남용을 막는 둑이지
     * 정확한 쿼터가 아니다(초대 상한과 같다) -- 정확해야 하면 요청자별 advisory lock 을 건다
     */
    private fun requireWithinRateLimit(userId: String) {
        val sent = noteResultMailRepository.countByRequestedBySince(userId, clock.instant().minus(rateLimit.window))
        if (sent < rateLimit.perRequester) return
        log.warn("회의 결과 메일 상한 거절: userId={}, count={}", userId, sent)
        throw NoteResultMailRateLimitedException()
    }
}
