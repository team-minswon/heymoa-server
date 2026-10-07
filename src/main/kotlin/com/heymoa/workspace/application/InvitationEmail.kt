package com.heymoa.workspace.application

import com.heymoa.common.application.email.EmailMessage
import com.heymoa.common.application.email.MailKind
import java.time.Instant

data class InvitationEmail(
    val invitationId: String,
    override val to: String,
    val workspaceName: String,
    val inviterName: String,
    val acceptUrl: String,
    val expiresAt: Instant,
) : EmailMessage {
    override val kind get() = MailKind.INVITATION
    override val referenceId get() = invitationId
}
