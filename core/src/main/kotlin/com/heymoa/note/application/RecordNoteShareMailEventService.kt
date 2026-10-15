package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteShareMailEventCommand
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * SES 가 보낸 발송 이벤트(받음·전달·지연·반송·거절·신고) 하나를 수신자 행에 반영합니다.
 *
 * 수신자는 발송 때 붙인 태그(`recipient_id`)로 찾고, 태그가 없으면 SES 메시지 id 로 찾습니다. 이벤트는 순서 없이 여러 번 올 수
 * 있어 상태는 앞으로만 옮깁니다([com.heymoa.note.domain.NoteShareMailRecipientStatus.canMoveTo]). 같은 이벤트가 또 와도 바뀌는
 * 것이 없습니다.
 *
 * 수신자 행을 잠그고 바꿉니다. 발송 소비자가 같은 행을 잠근 채 SES 를 부르는 중이면 그 커밋을 기다렸다가 반영합니다 — 응답보다
 * 이벤트가 먼저 와도 받음 기록이 이벤트 결과를 덮지 못합니다.
 */
@Service
class RecordNoteShareMailEventService(private val noteShareMailRepository: NoteShareMailRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: NoteShareMailEventCommand) {
        val recipient = command.recipientId?.let(noteShareMailRepository::findRecipientForUpdate)
            ?: command.messageId?.let(noteShareMailRepository::findRecipientForUpdateByMessageId)
        if (recipient == null) {
            log.info(
                "회의록 공유 메일 이벤트 무시: recipientId={}, messageId={}, status={}, reason=recipient_not_found",
                command.recipientId,
                command.messageId,
                command.status,
            )
            return
        }
        val before = recipient.status
        val changed = recipient.record(command.status, command.messageId, command.reason, command.occurredAt)
        noteShareMailRepository.saveRecipients(listOf(recipient))
        if (changed) {
            log.info(
                "회의록 공유 메일 상태 변경 완료: mailId={}, recipientId={}, from={}, to={}, reason={}",
                recipient.mailId,
                recipient.id,
                before,
                recipient.status,
                command.reason,
            )
        }
    }
}
