package com.heymoa.note.infra.email

import com.heymoa.note.application.NoteResultEmail
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.domain.singleLine
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine

/**
 * 모델이 쓴 평문 제목·본문을 공통 틀([MailLayout]) 위 `templates/email/note-result.html` 에 넣습니다. 본문은 `th:text` 가
 * 이스케이프해 마크업이 실리지 않고, 줄바꿈은 `white-space:pre-wrap` 이 살립니다. 사람이 시작한 메일이라 제목은 요청자가 정한
 * 그대로(접두어 없음)이고, 푸터는 누가 보냈는지·회신이 요청자에게 간다는 두 문장([MailFooter.OnBehalf])뿐입니다.
 * 요청자 이름은 한 줄로 접습니다.
 */
@Component
class NoteResultEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.NOTE_RESULT

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is NoteResultEmail) { "회의 결과 메일이 아닙니다: ${email.kind}" }
        val footer = footer(singleLine(email.requesterName))
        // 공통 틀의 자리 이름(`title`·`body`)과 겹치지 않게 본문은 `message` 로 넣는다(APP-1326)
        val context = MailLayout.context(preheader(email), ACTION_LABEL, email.noteUrl, footer).apply {
            setVariable("message", email.body)
        }
        return RenderedEmail(email.subject, templateEngine.process(TEMPLATE, context).trim(), text(email, footer))
    }

    private fun text(email: NoteResultEmail, footer: MailFooter): String =
        "${email.body}\n\n$ACTION_LABEL: ${email.noteUrl}\n\n${MailLayout.textFooter(footer)}"

    /** 받은편지함 미리보기는 본문 첫머리다 — 숨김 미리보기를 비우면 틀 뒤의 채움 문자 때문에 아무것도 안 보인다. */
    private fun preheader(email: NoteResultEmail) = singleLine(email.body).take(PREHEADER_MAX_LENGTH)

    private fun footer(requester: String) = MailFooter.OnBehalf(
        listOf("HeyMoa 에이전트가 ${requester}님의 요청으로 보낸 메일입니다.", "회신하면 ${requester}님에게 전달됩니다."),
    )

    companion object {
        const val TEMPLATE = "email/note-result"
        private const val ACTION_LABEL = "노트 보기"
        private const val PREHEADER_MAX_LENGTH = 90
    }
}
