package com.heymoa.workspace.application

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.MailKind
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
