package com.heymoa.workspace.infra.email

import com.heymoa.shared.application.WebLinks
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.shared.domain.singleLine
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import com.heymoa.workspace.application.InvitationEmail
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine

@Component
class InvitationEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.INVITATION

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is InvitationEmail) { "초대 메일이 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email), html(email), text(email))
    }

    fun subject(email: InvitationEmail): String = MailLayout.SUBJECT_PREFIX +
        text(email.language).subject(singleLine(email.inviterName), singleLine(email.workspaceName))

    fun html(email: InvitationEmail): String {
        val t = text(email.language)
        val inviter = singleLine(email.inviterName)
        val preheader = t.preheader(inviter, singleLine(email.workspaceName))
        val context = MailLayout.context(
            preheader,
            t.actionLabel,
            acceptUrl(email),
            MailFooter.Required,
            language = email.language,
        ).apply {
            setVariable("t", t)
            setVariable("heading", t.heading(email.workspaceName))
            setVariable("intro", listOf(t.invited(inviter, workspaceLabel(email)), t.join))
            setVariable("expiresAt", expiresAtText(email))
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: InvitationEmail): String {
        val t = text(email.language)
        return listOf(
            t.invited(singleLine(email.inviterName), workspaceLabel(email)),
            t.join,
            "",
            t.openBelow,
            acceptUrl(email),
            "",
            t.linkExpires(expiresAtText(email)),
            t.ignore,
        ).joinToString("\n") + "\n\n" + MailLayout.textFooter(MailFooter.Required, email.language)
    }

    private fun workspaceLabel(email: InvitationEmail): String {
        val name = singleLine(email.workspaceName)
        val word = text(email.language).workspaceWord
        return if (name.trimEnd().endsWith(word, ignoreCase = true)) name else text(email.language).withWord(name)
    }

    private fun acceptUrl(email: InvitationEmail) = WebLinks.fromMail(email.acceptUrl, kind)

    private fun expiresAtText(email: InvitationEmail): String {
        if (email.language == Language.EN) return MailLayout.at(email.expiresAt, Language.EN)
        val at = email.expiresAt.atZone(SERVICE_ZONE)
        val meridiem = if (at.hour < 12) "오전" else "오후"
        val hour = if (at.hour % 12 == 0) 12 else at.hour % 12
        val minute = if (at.minute == 0) "" else " ${at.minute}분"
        return "${at.monthValue}월 ${at.dayOfMonth}일 $meridiem ${hour}시$minute"
    }

    class Text(
        val title: String,
        val actionLabel: String,
        val workspaceWord: String,
        val join: String,
        val openBelow: String,
        val ignore: String,
        val subject: (inviter: String, workspace: String) -> String,
        val preheader: (inviter: String, workspace: String) -> String,
        val heading: (workspace: String) -> String,
        val invited: (inviter: String, workspaceLabel: String) -> String,
        val withWord: (workspace: String) -> String,
        val expiresBefore: String,
        val expiresAfter: String,
        val linkExpires: (at: String) -> String,
    )

    companion object {
        const val TEMPLATE = "email/invitation"

        private val KO = Text(
            title = "HeyMoa 워크스페이스 초대",
            actionLabel = "초대 수락하기",
            workspaceWord = "워크스페이스",
            join = "초대를 수락하면 바로 참여할 수 있습니다.",
            openBelow = "아래 주소를 열어 초대를 수락하세요.",
            ignore = "본인이 요청하지 않았다면 무시하세요.",
            subject = { inviter, workspace -> "${inviter}님이 ${workspace}에 초대했습니다" },
            preheader = { inviter, workspace -> "${inviter}님이 ${workspace}에 초대했습니다." },
            heading = { workspace -> "${workspace}에 초대합니다" },
            invited = { inviter, workspace -> "${inviter}님이 회원님을 ${workspace}에 초대했습니다." },
            withWord = { workspace -> "$workspace 워크스페이스" },
            expiresBefore = "",
            expiresAfter = "에 만료됩니다.",
            linkExpires = { at -> "이 링크는 ${at}에 만료됩니다." },
        )

        private val EN = Text(
            title = "HeyMoa workspace invitation",
            actionLabel = "Accept invitation",
            workspaceWord = "workspace",
            join = "Accept the invitation to join right away.",
            openBelow = "Open the link below to accept the invitation.",
            ignore = "If you weren't expecting this, you can ignore it.",
            subject = { inviter, workspace -> "$inviter invited you to $workspace" },
            preheader = { inviter, workspace -> "$inviter invited you to $workspace." },
            heading = { workspace -> "You're invited to $workspace" },
            invited = { inviter, workspace -> "$inviter invited you to $workspace." },
            withWord = { workspace -> "the $workspace workspace" },
            expiresBefore = "Expires ",
            expiresAfter = ".",
            linkExpires = { at -> "This link expires $at." },
        )

        fun text(language: Language): Text = when (language) {
            Language.KO -> KO
            Language.EN -> EN
        }
    }
}
