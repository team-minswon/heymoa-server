package com.heymoa.workspace.application

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import java.time.Instant

data class WorkspaceDeletedEmail(
    val workspaceId: String,
    override val to: String,
    val workspaceName: String,
    val deletedAt: Instant,
    val homeUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.WORKSPACE_DELETED
    override val referenceId get() = workspaceId
    override val fromName get() = "HeyMoa"
}

data class WorkspaceAdminTransferredEmail(
    val workspaceId: String,
    override val to: String,
    val workspaceName: String,
    val workspaceUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.WORKSPACE_ADMIN_TRANSFERRED
    override val referenceId get() = workspaceId
    override val fromName get() = "HeyMoa"
}
