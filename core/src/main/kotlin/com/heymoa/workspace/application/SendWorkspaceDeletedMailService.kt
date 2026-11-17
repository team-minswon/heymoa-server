package com.heymoa.workspace.application

import com.heymoa.shared.application.WebLinks
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.application.email.mailLanguage
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.application.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Instant

@Service
class SendWorkspaceDeletedMailService(
    private val users: UserRepository,
    private val emailSendPort: EmailSendPort,
    private val mailMetrics: MailMetrics,
    private val web: WebProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(workspaceId: String, recipientUserId: String, workspaceName: String, deletedAt: Instant) {
        val user = users.findById(recipientUserId)
        if (user == null || user.isDeleted) {
            log.info(
                "워크스페이스 삭제 메일 발송 건너뜀: workspaceId={}, targetUserId={}, reason=user_unavailable",
                workspaceId,
                recipientUserId,
            )
            return
        }
        val email = WorkspaceDeletedEmail(
            workspaceId = workspaceId,
            to = user.email,
            workspaceName = workspaceName,
            deletedAt = deletedAt,
            homeUrl = WebLinks.fromMail(web.baseUrl, MailKind.WORKSPACE_DELETED),
            language = mailLanguage(user.language),
        )
        try {
            emailSendPort.send(email)
        } catch (e: EmailRejectedException) {
            mailMetrics.failed(MailKind.WORKSPACE_DELETED)
            if (!e.byRecipient) throw e
            log.info(
                "워크스페이스 삭제 메일 발송 건너뜀: workspaceId={}, targetUserId={}, reason=recipient_invalid",
                workspaceId,
                recipientUserId,
            )
            return
        } catch (e: Exception) {
            mailMetrics.failed(MailKind.WORKSPACE_DELETED)
            throw e
        }
        mailMetrics.sent(MailKind.WORKSPACE_DELETED)
        log.info("워크스페이스 삭제 메일 발송 완료: workspaceId={}, targetUserId={}", workspaceId, recipientUserId)
    }
}
