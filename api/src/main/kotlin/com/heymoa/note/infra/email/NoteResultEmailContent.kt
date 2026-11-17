package com.heymoa.note.infra.email

import com.heymoa.note.application.NoteResultEmail
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.domain.singleLine
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine

@Component
class NoteResultEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.NOTE_RESULT

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is NoteResultEmail) { "회의 결과 메일이 아닙니다: ${email.kind}" }
        val t = text(email.language)
        val requester = singleLine(email.requesterName)
        val footer = MailFooter.OnBehalf(listOf(t.sentBy(requester), t.replyTo(requester)))
        // 공통 틀의 자리 이름(`title`·`body`)과 겹치면 틀이 갈아 끼우므로 본문은 `message` 로 넣습니다
        val context =
            MailLayout.context(
                preheader(email),
                t.actionLabel,
                email.noteUrl,
                footer,
                language = email.language,
            ).apply {
                setVariable("t", t)
                setVariable("message", email.body)
            }
        return RenderedEmail(email.subject, templateEngine.process(TEMPLATE, context).trim(), text(email, t, footer))
    }

    private fun text(email: NoteResultEmail, t: Text, footer: MailFooter): String =
        "${email.body}\n\n${t.actionLabel}: ${email.noteUrl}\n\n${MailLayout.textFooter(footer, email.language)}"

    /** 숨김 미리보기를 비우면 메일 앱이 틀 뒤의 채움 문자를 보여 미리보기가 빕니다. */
    private fun preheader(email: NoteResultEmail) = singleLine(email.body).take(PREHEADER_MAX_LENGTH)

    class Text(
        val title: String,
        val actionLabel: String,
        val sentBy: (requester: String) -> String,
        val replyTo: (requester: String) -> String,
    )

    companion object {
        const val TEMPLATE = "email/note-result"
        private const val PREHEADER_MAX_LENGTH = 90

        private val KO = Text(
            title = "HeyMoa 회의 결과",
            actionLabel = "노트 보기",
            sentBy = { "HeyMoa 에이전트가 ${it}님의 요청으로 보낸 메일입니다." },
            replyTo = { "회신하면 ${it}님에게 전달됩니다." },
        )

        private val EN = Text(
            title = "HeyMoa meeting results",
            actionLabel = "View note",
            sentBy = { "The HeyMoa agent sent this email at $it's request." },
            replyTo = { "Replies go to $it." },
        )

        fun text(language: Language): Text = when (language) {
            Language.KO -> KO
            Language.EN -> EN
        }
    }
}
