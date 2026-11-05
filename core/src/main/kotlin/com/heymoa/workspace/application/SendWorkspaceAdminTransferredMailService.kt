package com.heymoa.workspace.application

import com.heymoa.shared.application.WebLinks
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.application.email.mailLanguage
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 관리자를 넘겨받은 사람에게 안내 메일을 보낸다(PRO-69, APP-1381). 보내기 직전에 워크스페이스와 수신자를 다시 읽는다 — 그사이
 * 워크스페이스가 삭제 중이거나 수신자가 관리자가 아니게 됐거나 탈퇴했으면 보내지 않는다.
 */
@Service
class SendWorkspaceAdminTransferredMailService(
    private val workspaces: WorkspaceRepository,
    private val members: WorkspaceMemberRepository,
    private val users: UserRepository,
    private val emailSendPort: EmailSendPort,
    private val mailMetrics: MailMetrics,
    private val web: WebProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, recipientUserId: String) {
        val workspace = workspaces.findById(workspaceId)?.takeUnless { it.isDeleting }
        val member = members.findByWorkspaceIdAndUserId(workspaceId, recipientUserId)
            ?.takeIf { it.role == WorkspaceMemberRole.ADMIN }
        val user = users.findById(recipientUserId)?.takeUnless { it.isDeleted }
        if (workspace == null || member == null || user == null) {
            log.info(
                "관리자 승계 메일 발송 건너뜀: workspaceId={}, targetUserId={}, reason=unavailable",
                workspaceId,
                recipientUserId,
            )
            return
        }
        val email = WorkspaceAdminTransferredEmail(
            workspaceId = workspaceId,
            to = user.email,
            workspaceName = workspace.name,
            workspaceUrl = WebLinks.fromMail("${web.baseUrl}/w/$workspaceId", MailKind.WORKSPACE_ADMIN_TRANSFERRED),
            language = mailLanguage(user.language),
        )
        try {
            emailSendPort.send(email)
        } catch (e: EmailRejectedException) {
            mailMetrics.failed(MailKind.WORKSPACE_ADMIN_TRANSFERRED)
            if (!e.byRecipient) throw e
            log.info(
                "관리자 승계 메일 발송 건너뜀: workspaceId={}, targetUserId={}, reason=recipient_invalid",
                workspaceId,
                recipientUserId,
            )
            return
        } catch (e: Exception) {
            mailMetrics.failed(MailKind.WORKSPACE_ADMIN_TRANSFERRED)
            throw e
        }
        mailMetrics.sent(MailKind.WORKSPACE_ADMIN_TRANSFERRED)
        log.info("관리자 승계 메일 발송 완료: workspaceId={}, targetUserId={}", workspaceId, recipientUserId)
    }
}
