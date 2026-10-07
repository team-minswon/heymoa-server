package com.heymoa.note.application

import com.heymoa.common.application.email.EmailMessage
import com.heymoa.common.application.email.MailKind

/** 모델이 쓴 [subject]·[body](평문)를 고정 틀에 넣어 나가는 회의 결과 메일 한 통. 회신은 [replyTo] 로 요청자에게 간다. */
data class NoteResultEmail(
    val mailId: String,
    override val to: String,
    override val replyTo: String?,
    val requesterName: String,
    val subject: String,
    val body: String,
    val noteUrl: String,
) : EmailMessage {
    override val kind get() = MailKind.NOTE_RESULT
    override val referenceId get() = mailId
}
