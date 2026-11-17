package com.heymoa.note.application.dto

import com.heymoa.note.domain.NoteShareMail
import com.heymoa.note.domain.NoteShareMailRecipient
import com.heymoa.note.domain.NoteShareMailRecipientStatus
import java.time.Instant

data class NoteShareMailResult(val mailId: String, val requestedAt: Instant, val recipients: List<Recipient>) {
    val completed: Boolean get() = recipients.none { it.status == NoteShareMailRecipientStatus.PENDING }

    data class Recipient(val email: String, val status: NoteShareMailRecipientStatus)

    companion object {
        fun of(mail: NoteShareMail, recipients: List<NoteShareMailRecipient>) = NoteShareMailResult(
            mailId = requireNotNull(mail.id) { "저장되지 않은 공유 메일입니다." },
            requestedAt = requireNotNull(mail.createdAt) { "저장된 공유 메일에 접수 시각이 없습니다." },
            recipients = recipients.map { Recipient(it.email, it.status) },
        )
    }
}
