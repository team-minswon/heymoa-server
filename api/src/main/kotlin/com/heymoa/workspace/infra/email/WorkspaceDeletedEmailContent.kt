package com.heymoa.workspace.infra.email

import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import com.heymoa.workspace.application.WorkspaceDeletedEmail
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine

/** 워크스페이스 삭제 안내(PRO-69)의 제목·본문. 필수 메일 푸터이고 노트 내용은 싣지 않는다. */
@Component
class WorkspaceDeletedEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.WORKSPACE_DELETED

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is WorkspaceDeletedEmail) { "워크스페이스 삭제 안내가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(), html(email), text(email))
    }

    fun subject() = "${MailLayout.SUBJECT_PREFIX}$HEADING"

    fun html(email: WorkspaceDeletedEmail): String {
        val context = MailLayout.context(PREHEADER, ACTION_LABEL, email.homeUrl, MailFooter.Required).apply {
            setVariable("workspaceName", email.workspaceName)
            setVariable("deletedAt", MailLayout.at(email.deletedAt))
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: WorkspaceDeletedEmail): String = listOf(
        HEADING,
        "",
        "워크스페이스: ${email.workspaceName}",
        "삭제한 시각: ${MailLayout.at(email.deletedAt)}",
        "",
        NOTICE,
        "",
        "$ACTION_LABEL: ${email.homeUrl}",
    ).joinToString("\n") + "\n\n" + MailLayout.textFooter(MailFooter.Required)

    companion object {
        const val TEMPLATE = "email/workspace-deleted"
        const val HEADING = "워크스페이스가 삭제되었습니다"
        const val PREHEADER = "관리자가 워크스페이스를 삭제해 더는 들어갈 수 없습니다."
        const val NOTICE = "이 워크스페이스의 노트·전사·프로젝트는 차례로 지워지며 되돌릴 수 없습니다. 백업에는 최대 7일 남습니다."
        const val ACTION_LABEL = "HeyMoa 열기"
    }
}
