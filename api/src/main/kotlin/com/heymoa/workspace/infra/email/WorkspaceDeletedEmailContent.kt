package com.heymoa.workspace.infra.email

import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import com.heymoa.workspace.application.WorkspaceDeletedEmail
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine

/** 워크스페이스 삭제 안내(PRO-69)의 제목·본문. 필수 메일 푸터이고 노트 내용은 싣지 않는다. * 문구는 메일 언어마다 한 벌이다([Text], APP-1509).
 */
@Component
class WorkspaceDeletedEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.WORKSPACE_DELETED

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is WorkspaceDeletedEmail) { "워크스페이스 삭제 안내가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email.language), html(email), text(email))
    }

    fun subject(language: Language = Language.KO) = "${MailLayout.SUBJECT_PREFIX}${text(language).heading}"

    fun html(email: WorkspaceDeletedEmail): String {
        val t = text(email.language)
        val context =
            MailLayout.context(
                t.preheader,
                t.actionLabel,
                email.homeUrl,
                MailFooter.Required,
                language = email.language,
            )
                .apply {
                    setVariable("t", t)
                    setVariable("workspaceName", email.workspaceName)
                    setVariable("deletedAt", MailLayout.at(email.deletedAt, email.language))
                }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: WorkspaceDeletedEmail): String {
        val t = text(email.language)
        return listOf(
            t.heading,
            "",
            "${t.workspaceLabel}: ${email.workspaceName}",
            "${t.deletedAtLabel}: ${MailLayout.at(email.deletedAt, email.language)}",
            "",
            t.notice,
            "",
            "${t.actionLabel}: ${email.homeUrl}",
        ).joinToString("\n") + "\n\n" + MailLayout.textFooter(MailFooter.Required, email.language)
    }

    /** 삭제 안내 문구 한 벌. */
    class Text(
        val title: String,
        val heading: String,
        val preheader: String,
        val notice: String,
        val actionLabel: String,
        val workspaceLabel: String,
        val deletedAtLabel: String,
    )

    companion object {
        const val TEMPLATE = "email/workspace-deleted"
        const val HEADING = "워크스페이스가 삭제되었습니다"
        const val PREHEADER = "관리자가 워크스페이스를 삭제해 더는 들어갈 수 없습니다."
        const val NOTICE = "이 워크스페이스의 노트·전사·프로젝트는 차례로 지워지며 되돌릴 수 없습니다. 백업에는 최대 7일 남습니다."
        const val ACTION_LABEL = "HeyMoa 열기"

        private val KO = Text("HeyMoa 워크스페이스 삭제", HEADING, PREHEADER, NOTICE, ACTION_LABEL, "워크스페이스", "삭제한 시각")

        private val EN = Text(
            title = "HeyMoa workspace deleted",
            heading = "A workspace was deleted",
            preheader = "An admin deleted the workspace, so you can no longer access it.",
            notice = "Its notes, transcripts, and projects are being deleted and can't be restored. " +
                "Backups keep them for up to 7 days.",
            actionLabel = "Open HeyMoa",
            workspaceLabel = "Workspace",
            deletedAtLabel = "Deleted at",
        )

        fun text(language: Language): Text = when (language) {
            Language.KO -> KO
            Language.EN -> EN
        }
    }
}
