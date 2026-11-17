package com.heymoa.note.domain

import java.time.Instant

class NoteShareMailRecipient private constructor(
    val id: String?,
    val mailId: String,
    val email: String,
    status: NoteShareMailRecipientStatus,
    sentAt: Instant?,
) {
    var status: NoteShareMailRecipientStatus = status
        private set

    var sentAt: Instant? = sentAt
        private set

    val isPending: Boolean get() = status == NoteShareMailRecipientStatus.PENDING

    fun markSent(at: Instant) {
        status = NoteShareMailRecipientStatus.SENT
        sentAt = at
    }

    fun markFailed() {
        status = NoteShareMailRecipientStatus.FAILED
    }

    companion object {
        fun of(mailId: String, email: String) =
            NoteShareMailRecipient(null, mailId, email, NoteShareMailRecipientStatus.PENDING, null)

        fun restore(id: String, mailId: String, email: String, status: NoteShareMailRecipientStatus, sentAt: Instant?) =
            NoteShareMailRecipient(id, mailId, email, status, sentAt)
    }
}
