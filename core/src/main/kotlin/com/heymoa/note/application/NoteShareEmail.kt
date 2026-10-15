package com.heymoa.note.application

import com.heymoa.shared.application.email.EmailAttachment
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.domain.singleLine
import java.time.Instant

/**
 * 회의록 PDF 를 붙여 나가는 공유 메일 한 통. 보낸 사람 표시는 요청자 이름이고 주소는 늘 우리 발신 주소입니다. 회신은 [replyTo] 로
 * 요청자에게 갑니다. 본문에 회의록 내용은 싣지 않습니다.
 */
class NoteShareEmail(
    val mailId: String,
    val recipientId: String,
    override val to: String,
    override val replyTo: String?,
    requesterName: String,
    val subject: String,
    val noteTitle: String,
    val meetingAt: Instant,
    val message: String?,
    attachment: EmailAttachment,
) : EmailMessage {
    override val kind get() = MailKind.NOTE_SHARE
    override val referenceId get() = mailId

    /** 이름이 헤더에 실리므로 한 줄로 접습니다. 이름이 없으면 서비스 이름만 둡니다. */
    val requesterName: String = singleLine(requesterName).take(MAX_NAME_LENGTH)

    override val fromName: String = if (this.requesterName.isEmpty()) "HeyMoa" else "${this.requesterName} (HeyMoa)"

    override val attachments: List<EmailAttachment> = listOf(attachment)

    /** SES 이벤트가 이 태그를 돌려줍니다. 수신자 행을 바로 찾고, 접수 응답을 잃어도 이벤트로 어느 수신자인지 압니다. */
    override val tags: Map<String, String> =
        mapOf(TAG_KIND to MailKind.NOTE_SHARE.name, TAG_MAIL_ID to mailId, TAG_RECIPIENT_ID to recipientId)

    companion object {
        const val TAG_KIND = "heymoa_kind"
        const val TAG_MAIL_ID = "mail_id"
        const val TAG_RECIPIENT_ID = "recipient_id"

        private const val MAX_NAME_LENGTH = 50
    }
}
