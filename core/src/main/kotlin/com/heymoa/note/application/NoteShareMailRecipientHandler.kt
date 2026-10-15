package com.heymoa.note.application

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 공유 메일 수신자 한 명에게 한 번만 보냅니다. [NoteResultMailRecipientHandler] 와 같은 모양입니다 — 같은 봉투가 두 번 배달돼
 * 두 소비자가 함께 돌아도, 수신자 행을 잠근 채 `sent_at` 을 다시 보고 보내므로 한쪽만 보냅니다.
 *
 * 수신자마다 새 트랜잭션입니다. 잠금은 메일 한 통을 보내는 동안만 쥐고, 뒤 수신자가 실패해도 앞 수신자의 `sent_at` 은 커밋돼
 * 남습니다.
 */
@Component
class NoteShareMailRecipientHandler(
    private val noteShareMailRepository: NoteShareMailRepository,
    private val clock: Clock,
) {
    /**
     * [recipientId] 를 잠그고 아직 안 나갔으면 [send] 한 뒤 `sent_at` 을 찍습니다. [send] 가 던지면 아무것도 찍지 않고 그대로
     * 던집니다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun sendOnce(recipientId: String, send: () -> Unit): NoteResultMailRecipientHandler.SendResult {
        val recipient = noteShareMailRepository.findRecipientForUpdate(recipientId)
            ?: return NoteResultMailRecipientHandler.SendResult.NOT_FOUND
        if (recipient.sentAt != null) return NoteResultMailRecipientHandler.SendResult.ALREADY_SENT
        send()
        // 보낸 뒤에 찍습니다. 먼저 찍으면 실패한 메일이 보낸 것으로 남아 재배달이 와도 안 나갑니다
        recipient.markSent(clock.instant())
        noteShareMailRepository.saveRecipients(listOf(recipient))
        return NoteResultMailRecipientHandler.SendResult.SENT
    }
}
