package com.heymoa.note.application

import com.heymoa.shared.application.email.EmailAttachment
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.domain.singleLine
import java.time.Instant

class NoteShareEmail(
    val mailId: String,
    override val to: String,
    override val replyTo: String?,
    requesterName: String,
    val subject: String,
    val noteTitle: String,
    val meetingAt: Instant,
    val message: String?,
    attachment: EmailAttachment,
    override val recipientId: String? = null,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.NOTE_SHARE
    override val referenceId get() = mailId

    val requesterName: String = singleLine(requesterName).take(MAX_NAME_LENGTH)

    override val fromName: String = if (this.requesterName.isEmpty()) "HeyMoa" else "${this.requesterName} (HeyMoa)"

    override val attachments: List<EmailAttachment> = listOf(attachment)

    private companion object {
        const val MAX_NAME_LENGTH = 50
    }
}
