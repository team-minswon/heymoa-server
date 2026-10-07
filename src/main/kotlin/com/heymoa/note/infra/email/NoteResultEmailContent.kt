package com.heymoa.note.infra.email

import com.heymoa.common.application.email.EmailContent
import com.heymoa.common.application.email.EmailMessage
import com.heymoa.common.application.email.MailKind
import com.heymoa.common.application.email.RenderedEmail
import com.heymoa.common.domain.singleLine
import com.heymoa.note.application.NoteResultEmail
import org.springframework.stereotype.Component
import org.thymeleaf.context.Context
import org.thymeleaf.spring6.SpringTemplateEngine

/**
 * 모델이 쓴 평문 제목·본문을 고정 틀(`templates/email/note-result.html`)에 넣는다. 본문은 `th:text` 가 이스케이프해
 * 마크업이 실리지 않고, 줄바꿈은 `white-space:pre-wrap` 이 살린다. 요청자 이름은 평문에서 한 줄로 접는다.
 */
@Component
class NoteResultEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.NOTE_RESULT

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is NoteResultEmail) { "회의 결과 메일이 아닙니다: ${email.kind}" }
        val context = Context().apply {
            setVariable("body", email.body)
            setVariable("noteUrl", email.noteUrl)
            setVariable("requesterName", singleLine(email.requesterName))
        }
        return RenderedEmail(email.subject, templateEngine.process(TEMPLATE, context).trim(), text(email))
    }

    private fun text(email: NoteResultEmail): String =
        """
        ${email.body}

        ---
        노트 보기: ${email.noteUrl}
        HeyMoa 에이전트가 ${singleLine(
            email.requesterName,
        )}님의 요청으로 보낸 메일입니다. 회신하면 ${singleLine(email.requesterName)}님에게 전달됩니다.
        """.trimIndent()

    companion object {
        const val TEMPLATE = "email/note-result"
    }
}
