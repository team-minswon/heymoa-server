package com.heymoa.note.application

import com.heymoa.shared.application.email.EmailRejectedException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class NoteShareMailRecipientHandler(
    private val noteShareMailRepository: NoteShareMailRepository,
    private val clock: Clock,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun sendOnce(recipientId: String, send: () -> Unit): Result {
        val recipient = noteShareMailRepository.findRecipientForUpdate(recipientId) ?: return Result.NotFound
        if (!recipient.isPending) return Result.AlreadyHandled
        try {
            send()
        } catch (e: EmailRejectedException) {
            recipient.markFailed()
            noteShareMailRepository.saveRecipients(listOf(recipient))
            return Result.Rejected(e.errorCode)
        }
        recipient.markSent(clock.instant())
        noteShareMailRepository.saveRecipients(listOf(recipient))
        return Result.Sent
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun failPending(recipientId: String) {
        val recipient = noteShareMailRepository.findRecipientForUpdate(recipientId) ?: return
        if (!recipient.isPending) return
        recipient.markFailed()
        noteShareMailRepository.saveRecipients(listOf(recipient))
    }

    sealed interface Result {
        data object Sent : Result

        data class Rejected(val reason: String) : Result

        data object AlreadyHandled : Result

        data object NotFound : Result
    }
}
