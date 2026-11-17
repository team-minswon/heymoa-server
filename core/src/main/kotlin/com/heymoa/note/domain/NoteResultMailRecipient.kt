package com.heymoa.note.domain

import java.time.Instant

class NoteResultMailRecipient private constructor(
    val id: String?,
    val mailId: String,
    val userId: String,
    sentAt: Instant?,
) {
    var sentAt: Instant? = sentAt
        private set

    fun markSent(at: Instant) {
        sentAt = at
    }

    companion object {
        fun of(mailId: String, userId: String) = NoteResultMailRecipient(null, mailId, userId, null)

        fun restore(id: String, mailId: String, userId: String, sentAt: Instant?) =
            NoteResultMailRecipient(id, mailId, userId, sentAt)
    }
}
