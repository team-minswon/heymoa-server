package com.heymoa.workspace.infra.email

import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import com.heymoa.workspace.application.WorkspaceAdminTransferredEmail
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine

/** 관리자 승계 안내(PRO-69)의 제목·본문. 필수 메일 푸터다. * 문구는 메일 언어마다 한 벌이다([Text], APP-1509).
 */
@Component
class WorkspaceAdminTransferredEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.WORKSPACE_ADMIN_TRANSFERRED

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is WorkspaceAdminTransferredEmail) { "관리자 승계 안내가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email.language), html(email), text(email))
    }

    fun subject(language: Language = Language.KO) = "${MailLayout.SUBJECT_PREFIX}${text(language).heading}"

    fun html(email: WorkspaceAdminTransferredEmail): String {
        val t = text(email.language)
        val context = MailLayout.context(
            t.preheader,
            t.actionLabel,
            email.workspaceUrl,
            MailFooter.Required,
            language = email.language,
        ).apply {
            setVariable("t", t)
            setVariable("workspaceName", email.workspaceName)
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: WorkspaceAdminTransferredEmail): String {
        val t = text(email.language)
        return listOf(
            t.heading,
            "",
            "${t.workspaceLabel}: ${email.workspaceName}",
            "",
            t.notice,
            "",
            "${t.actionLabel}: ${email.workspaceUrl}",
        ).joinToString("\n") + "\n\n" + MailLayout.textFooter(MailFooter.Required, email.language)
    }

    /** 관리자 승계 안내 문구 한 벌. */
    class Text(
        val title: String,
        val heading: String,
        val preheader: String,
        val notice: String,
        val actionLabel: String,
        val workspaceLabel: String,
    )

    companion object {
        const val TEMPLATE = "email/workspace-admin-transferred"
        const val HEADING = "워크스페이스 관리자가 되었습니다"
        const val PREHEADER = "이전 관리자가 계정을 탈퇴하면서 관리자를 넘겼습니다."
        const val NOTICE = "이전 관리자가 계정을 탈퇴하면서 이 워크스페이스의 관리자를 넘겼습니다. 이제 멤버 초대·역할 변경·삭제를 할 수 있습니다."
        const val ACTION_LABEL = "워크스페이스 열기"

        private val KO = Text("HeyMoa 관리자 승계", HEADING, PREHEADER, NOTICE, ACTION_LABEL, "워크스페이스")

        private val EN = Text(
            title = "HeyMoa admin transfer",
            heading = "You're now a workspace admin",
            preheader = "The previous admin deleted their account and made you the admin.",
            notice = "The previous admin deleted their account and made you the admin of this workspace. " +
                "You can now invite members, change roles, and delete the workspace.",
            actionLabel = "Open workspace",
            workspaceLabel = "Workspace",
        )

        fun text(language: Language): Text = when (language) {
            Language.KO -> KO
            Language.EN -> EN
        }
    }
}
