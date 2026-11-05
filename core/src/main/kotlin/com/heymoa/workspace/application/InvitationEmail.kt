package com.heymoa.workspace.application

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.domain.singleLine
import java.time.Instant

data class InvitationEmail(
    val invitationId: String,
    override val to: String,
    val workspaceName: String,
    val inviterName: String,
    val acceptUrl: String,
    val expiresAt: Instant,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.INVITATION
    override val referenceId get() = invitationId

    /** 「{초대자} (HeyMoa)」. 주소는 늘 `no-reply@` 이고, 따옴표·꺾쇠는 발송기가 이름 전체를 RFC 2047 로 인코딩해 막습니다. */
    override val fromName: String
        get() = singleLine(inviterName).let { if (it.isEmpty()) "HeyMoa" else "$it (HeyMoa)" }
}
