package com.heymoa.note.application

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class NoteResultMailRecipientHandler(
    private val noteResultMailRepository: NoteResultMailRepository,
    private val clock: Clock,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun sendOnce(recipientId: String, send: () -> Unit): SendResult {
        val recipient = noteResultMailRepository.findRecipientForUpdate(recipientId) ?: return SendResult.NOT_FOUND
        if (recipient.sentAt != null) return SendResult.ALREADY_SENT
        send()
        recipient.markSent(clock.instant())
        noteResultMailRepository.saveRecipients(listOf(recipient))
        return SendResult.SENT
    }

    enum class SendResult { SENT, ALREADY_SENT, NOT_FOUND }
}
