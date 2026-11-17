package com.heymoa.note.application

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind

data class NoteResultEmail(
    val mailId: String,
    override val to: String,
    override val replyTo: String?,
    val requesterName: String,
    val subject: String,
    val body: String,
    val noteUrl: String,
    override val recipientId: String? = null,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.NOTE_RESULT
    override val referenceId get() = mailId
}
