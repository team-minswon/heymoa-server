package com.heymoa.note.application

import com.heymoa.shared.application.email.EmailRejectedException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 공유 메일 수신자 한 명에게 한 번만 보냅니다. [NoteResultMailRecipientHandler] 와 같은 모양입니다 — 같은 봉투가 두 번 배달돼
 * 두 소비자가 함께 돌아도, 수신자 행을 잠근 채 상태를 다시 보고 보내므로 한쪽만 보냅니다.
 *
 * 수신자마다 새 트랜잭션입니다. 잠금은 메일 한 통을 보내는 동안만 쥐고, 뒤 수신자가 실패해도 앞 수신자의 상태는 커밋돼 남습니다.
 */
@Component
class NoteShareMailRecipientHandler(
    private val noteShareMailRepository: NoteShareMailRepository,
    private val clock: Clock,
) {
    /**
     * [recipientId] 를 잠그고 아직 대기 중이면 [send] 한 뒤 SES 가 받은 것으로 찍습니다. SES 가 받는 사람 탓으로 거절하면
     * 실패로 찍고 던지지 않습니다 — 다시 보내도 같은 결과라 큐에 돌려보내지 않습니다. 그 밖의 예외는 아무것도 찍지 않고
     * 그대로 던져 큐가 다시 보냅니다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun sendOnce(recipientId: String, send: () -> String?): Result {
        val recipient = noteShareMailRepository.findRecipientForUpdate(recipientId) ?: return Result.NotFound
        if (!recipient.isPending) return Result.AlreadyHandled
        val messageId = try {
            send()
        } catch (e: EmailRejectedException) {
            recipient.reject(e.reason, clock.instant())
            noteShareMailRepository.saveRecipients(listOf(recipient))
            return Result.Rejected(e.reason)
        }
        // 보낸 뒤에 찍습니다. 먼저 찍으면 실패한 메일이 보낸 것으로 남아 재배달이 와도 안 나갑니다
        recipient.accept(messageId, clock.instant())
        noteShareMailRepository.saveRecipients(listOf(recipient))
        return Result.Sent
    }

    /**
     * 보낼 수 없게 된 수신자를 잠그고 아직 대기 중이면 실패로 끝냅니다. 첨부 PDF 가 만료돼 없어진 경우처럼 다시 해도 같은
     * 자리입니다 — 안 끝내면 조회가 영영 진행 중으로 남습니다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun failPending(recipientId: String, reason: String) {
        val recipient = noteShareMailRepository.findRecipientForUpdate(recipientId) ?: return
        if (!recipient.isPending) return
        recipient.reject(reason, clock.instant())
        noteShareMailRepository.saveRecipients(listOf(recipient))
    }

    sealed interface Result {
        data object Sent : Result

        /** SES 가 받는 사람 탓으로 거절했습니다. [reason] 은 SES 오류 코드입니다. */
        data class Rejected(val reason: String) : Result

        /** 다른 소비자가 먼저 보냈거나 SES 이벤트가 이미 결과를 알려 줬습니다. */
        data object AlreadyHandled : Result

        data object NotFound : Result
    }
}
