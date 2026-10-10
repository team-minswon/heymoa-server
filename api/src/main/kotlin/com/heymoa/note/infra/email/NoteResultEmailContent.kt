package com.heymoa.note.infra.email

import com.heymoa.note.application.NoteResultEmail
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.domain.singleLine
import org.springframework.stereotype.Component
import org.thymeleaf.context.Context
import org.thymeleaf.spring6.SpringTemplateEngine

/**
 * 모델이 쓴 평문 제목·본문을 고정 틀(`templates/email/note-result.html`)에 넣습니다. 본문은 `th:text` 가 이스케이프해
 * 마크업이 실리지 않고, 줄바꿈은 `white-space:pre-wrap` 이 살립니다. 요청자 이름은 한 줄로 접고, 꼬리말 문구는 HTML 과 평문이
 * [footerLines] 를 같이 씁니다(HTML 은 두 문장 사이에 `<br>` 을, 평문은 공백을 둡니다).
 */
@Component
class NoteResultEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.NOTE_RESULT

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is NoteResultEmail) { "회의 결과 메일이 아닙니다: ${email.kind}" }
        val requester = singleLine(email.requesterName)
        val context = Context().apply {
            setVariable("body", email.body)
            setVariable("noteUrl", email.noteUrl)
            setVariable("footer", footerLines(requester))
        }
        return RenderedEmail(email.subject, templateEngine.process(TEMPLATE, context).trim(), text(email, requester))
    }

    private fun text(email: NoteResultEmail, requester: String): String = listOf(
        email.body,
        "",
        "---",
        "노트 보기: ${email.noteUrl}",
        footerLines(requester).joinToString(" "),
    ).joinToString("\n")

    private fun footerLines(requester: String): List<String> = listOf(
        "HeyMoa 에이전트가 ${requester}님의 요청으로 보낸 메일입니다.",
        "회신하면 ${requester}님에게 전달됩니다.",
    )

    companion object {
        const val TEMPLATE = "email/note-result"
    }
}
