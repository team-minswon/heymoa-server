package com.heymoa.note.infra.email

import com.heymoa.note.application.NoteShareEmail
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.shared.domain.singleLine
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 회의록 PDF 를 붙인 공유 메일의 짧은 안내를 공통 틀([MailLayout]) 위 `templates/email/note-share.html` 에 넣습니다. 보낸 사람의
 * 메시지는 `th:text` 가 이스케이프해 마크업이 실리지 않고, 줄바꿈은 `white-space:pre-wrap` 이 살립니다. 회의록 내용은 본문에
 * 싣지 않고 첨부로만 보내므로 버튼이 없습니다. 사람이 시작한 메일이라 푸터는 [MailFooter.OnBehalf] 이고 수신거부 링크가 없습니다.
 * 틀 문구는 메일 언어마다 한 벌입니다([Text], APP-1509). 제목·메시지는 보낸 사람이 쓴 그대로입니다.
 */
@Component
class NoteShareEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.NOTE_SHARE

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is NoteShareEmail) { "회의록 공유 메일이 아닙니다: ${email.kind}" }
        val t = text(email.language)
        val meetingAt = meetingAtText(email.meetingAt, email.language)
        val who = singleLine(email.requesterName).ifEmpty { t.anonymous }
        val footer = MailFooter.OnBehalf(listOf(t.sentBy(who), t.replyTo(who)))
        val preheader = t.preheader(who, singleLine(email.noteTitle))
        val context = MailLayout.context(preheader, null, null, footer, language = email.language).apply {
            setVariable("t", t)
            setVariable("message", email.message)
            setVariable("noteTitle", email.noteTitle)
            setVariable("meetingAt", meetingAt)
            setVariable("guide", t.guide)
        }
        return RenderedEmail(
            email.subject,
            templateEngine.process(TEMPLATE, context).trim(),
            text(email, t, meetingAt, footer),
        )
    }

    private fun text(email: NoteShareEmail, t: Text, meetingAt: String, footer: MailFooter): String = listOfNotNull(
        email.message?.let { "$it\n" },
        "${t.titleLabel}: ${singleLine(email.noteTitle)}",
        "${t.dateLabel}: $meetingAt",
        "",
        t.guide,
        "",
        MailLayout.textFooter(footer, email.language),
    ).joinToString("\n")

    /** `2026년 10월 15일 오후 2시 30분`(KST). 정각이면 분을 생략합니다. 영어판은 `Oct 15, 2026, 2:30 PM KST` 입니다. */
    private fun meetingAtText(instant: Instant, language: Language): String {
        val at = instant.atZone(SERVICE_ZONE)
        if (language == Language.EN) return at.format(if (at.minute == 0) EN_AT_HOUR else EN_AT) + " KST"
        val meridiem = if (at.hour < 12) "오전" else "오후"
        // 12시간제에서 자정과 정오는 둘 다 12다
        val hour = if (at.hour % 12 == 0) 12 else at.hour % 12
        val minute = if (at.minute == 0) "" else " ${at.minute}분"
        return "${at.year}년 ${at.monthValue}월 ${at.dayOfMonth}일 $meridiem ${hour}시$minute"
    }

    /** 공유 메일 문구 한 벌. 보낸 사람 이름이 들어가는 문장은 함수입니다. */
    class Text(
        val title: String,
        val titleLabel: String,
        val dateLabel: String,
        val guide: String,
        val anonymous: String,
        val sentBy: (who: String) -> String,
        val replyTo: (who: String) -> String,
        val preheader: (who: String, noteTitle: String) -> String,
    )

    companion object {
        const val TEMPLATE = "email/note-share"

        private val KO = Text(
            title = "HeyMoa 회의록",
            titleLabel = "회의명",
            dateLabel = "일시",
            guide = "첨부한 회의록 PDF를 확인하세요.",
            anonymous = "HeyMoa 사용자",
            sentBy = { "${it}님이 HeyMoa 에서 보낸 회의록입니다." },
            replyTo = { "회신하면 ${it}님에게 전달됩니다." },
            preheader = { who, title -> "${who}님이 보낸 \"$title\" 회의록입니다." },
        )

        private val EN = Text(
            title = "HeyMoa meeting notes",
            titleLabel = "Meeting",
            dateLabel = "Date",
            guide = "The meeting notes are attached as a PDF.",
            anonymous = "A HeyMoa user",
            sentBy = { "$it sent these meeting notes from HeyMoa." },
            replyTo = { "Replies go to $it." },
            preheader = { who, title -> "$who sent you the meeting notes for \"$title\"." },
        )

        private val EN_AT = DateTimeFormatter.ofPattern("MMM d, yyyy, h:mm a", Locale.US)
        private val EN_AT_HOUR = DateTimeFormatter.ofPattern("MMM d, yyyy, h a", Locale.US)

        fun text(language: Language): Text = when (language) {
            Language.KO -> KO
            Language.EN -> EN
        }
    }
}
