package com.heymoa.note.application

import com.heymoa.note.domain.NoteResultMail
import com.heymoa.note.domain.NoteResultMailRecipient
import java.time.Instant

interface NoteResultMailRepository {
    fun save(mail: NoteResultMail): NoteResultMail

    fun saveRecipients(recipients: List<NoteResultMailRecipient>): List<NoteResultMailRecipient>

    fun findById(mailId: String): NoteResultMail?

    fun findRecipientForUpdate(recipientId: String): NoteResultMailRecipient?

    fun findRecipients(mailId: String): List<NoteResultMailRecipient>

    fun countByRequestedBySince(requestedBy: String, since: Instant): Long
}
