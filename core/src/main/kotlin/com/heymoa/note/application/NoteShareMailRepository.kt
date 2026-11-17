package com.heymoa.note.application

import com.heymoa.note.domain.NoteShareMail
import com.heymoa.note.domain.NoteShareMailRecipient

interface NoteShareMailRepository {
    fun save(mail: NoteShareMail): NoteShareMail

    fun saveRecipients(recipients: List<NoteShareMailRecipient>): List<NoteShareMailRecipient>

    fun findById(mailId: String): NoteShareMail?

    fun findRecipientForUpdate(recipientId: String): NoteShareMailRecipient?

    fun findRecipients(mailId: String): List<NoteShareMailRecipient>
}
