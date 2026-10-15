package com.heymoa.note.infra.email

import com.heymoa.note.application.NoteShareEmail
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.domain.SERVICE_ZONE
import org.springframework.stereotype.Component
import org.thymeleaf.context.Context
import org.thymeleaf.spring6.SpringTemplateEngine
import java.time.Instant

/**
 * 회의록 PDF 를 붙인 공유 메일의 짧은 안내를 고정 틀(`templates/email/note-share.html`)에 넣습니다. 보낸 사람의 메시지는
 * `th:text` 가 이스케이프해 마크업이 실리지 않고, 줄바꿈은 `white-space:pre-wrap` 이 살립니다. 회의록 내용은 본문에 싣지 않고
 * 첨부로만 보냅니다. 문구는 HTML 과 평문이 같은 함수를 씁니다.
 */
@Component
class NoteShareEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.NOTE_SHARE

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is NoteShareEmail) { "회의록 공유 메일이 아닙니다: ${email.kind}" }
        val meetingAt = meetingAtText(email.meetingAt)
        val context = Context().apply {
            setVariable("message", email.message)
            setVariable("noteTitle", email.noteTitle)
            setVariable("meetingAt", meetingAt)
            setVariable("guide", GUIDE)
            setVariable("footer", footerLines(email.requesterName))
        }
        return RenderedEmail(email.subject, templateEngine.process(TEMPLATE, context).trim(), text(email, meetingAt))
    }

    private fun text(email: NoteShareEmail, meetingAt: String): String = listOfNotNull(
        email.message?.let { "$it\n" },
        "회의명: ${email.noteTitle}",
        "일시: $meetingAt",
        "",
        GUIDE,
        "",
        "---",
        footerLines(email.requesterName).joinToString(" "),
    ).joinToString("\n")

    private fun footerLines(requester: String): List<String> {
        val who = requester.ifEmpty { "HeyMoa 사용자" }
        return listOf("${who}님이 HeyMoa 에서 보낸 회의록입니다.", "회신하면 ${who}님에게 전달됩니다.")
    }

    /** `2026년 10월 15일 오후 2시 30분`(KST). 정각이면 분을 생략합니다. */
    private fun meetingAtText(instant: Instant): String {
        val at = instant.atZone(SERVICE_ZONE)
        val meridiem = if (at.hour < 12) "오전" else "오후"
        // 12시간제에서 자정과 정오는 둘 다 12다
        val hour = if (at.hour % 12 == 0) 12 else at.hour % 12
        val minute = if (at.minute == 0) "" else " ${at.minute}분"
        return "${at.year}년 ${at.monthValue}월 ${at.dayOfMonth}일 $meridiem ${hour}시$minute"
    }

    companion object {
        const val TEMPLATE = "email/note-share"
        private const val GUIDE = "첨부한 회의록 PDF를 확인하세요."
    }
}
