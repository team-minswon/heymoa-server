package com.heymoa.note.application

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind

/** 모델이 쓴 [subject]·[body](평문)를 고정 틀에 넣어 나가는 회의 결과 메일 한 통. 회신은 [replyTo] 로 요청자에게 갑니다. */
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
