package com.heymoa.workspace.infra.email

import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import com.heymoa.workspace.application.WorkspaceAdminTransferredEmail
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine

/** 관리자 승계 안내(PRO-69)의 제목·본문. 필수 메일 푸터다. */
@Component
class WorkspaceAdminTransferredEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.WORKSPACE_ADMIN_TRANSFERRED

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is WorkspaceAdminTransferredEmail) { "관리자 승계 안내가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(), html(email), text(email))
    }

    fun subject() = "${MailLayout.SUBJECT_PREFIX}$HEADING"

    fun html(email: WorkspaceAdminTransferredEmail): String {
        val context = MailLayout.context(PREHEADER, ACTION_LABEL, email.workspaceUrl, MailFooter.Required).apply {
            setVariable("workspaceName", email.workspaceName)
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: WorkspaceAdminTransferredEmail): String = listOf(
        HEADING,
        "",
        "워크스페이스: ${email.workspaceName}",
        "",
        NOTICE,
        "",
        "$ACTION_LABEL: ${email.workspaceUrl}",
    ).joinToString("\n") + "\n\n" + MailLayout.textFooter(MailFooter.Required)

    companion object {
        const val TEMPLATE = "email/workspace-admin-transferred"
        const val HEADING = "워크스페이스 관리자가 되었습니다"
        const val PREHEADER = "이전 관리자가 계정을 탈퇴하면서 관리자를 넘겼습니다."
        const val NOTICE = "이전 관리자가 계정을 탈퇴하면서 이 워크스페이스의 관리자를 넘겼습니다. 이제 멤버 초대·역할 변경·삭제를 할 수 있습니다."
        const val ACTION_LABEL = "워크스페이스 열기"
    }
}
