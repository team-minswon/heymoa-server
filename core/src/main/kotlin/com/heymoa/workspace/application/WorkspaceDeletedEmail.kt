package com.heymoa.workspace.application

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import java.time.Instant

/** 워크스페이스가 삭제됐다는 안내(PRO-69, APP-1380). 거래성 필수 메일이고 노트 내용은 싣지 않는다. */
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

/** 탈퇴한 관리자에게서 관리자를 넘겨받았다는 안내(PRO-69, APP-1381). 필수 메일이고 버튼이 그 워크스페이스를 연다. */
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
