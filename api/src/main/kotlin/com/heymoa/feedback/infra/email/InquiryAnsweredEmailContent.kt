package com.heymoa.feedback.infra.email

import com.heymoa.feedback.application.InquiryAnsweredEmail
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine

@Component
class InquiryAnsweredEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.INQUIRY_ANSWERED

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is InquiryAnsweredEmail) { "문의 답변 안내가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email.language), html(email), text(email))
    }

    fun subject(language: Language = Language.KO) = "${MailLayout.SUBJECT_PREFIX}${text(language).heading}"

    fun html(email: InquiryAnsweredEmail): String {
        val t = text(email.language)
        val question = question(email.question)
        val context = MailLayout.context(
            t.preheader,
            t.actionLabel,
            email.inquiryUrl,
            footer(email),
            language = email.language,
        ).apply {
            setVariable("t", t)
            setVariable("questionLabel", questionLabel(email))
            setVariable("question", paragraphs(question.text).map { it.map(::segments) })
            setVariable("questionCut", question.cut)
            setVariable("answer", paragraphs(email.answer).map { it.map(::segments) })
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: InquiryAnsweredEmail): String {
        val t = text(email.language)
        val question = question(email.question)
        val quoted = paragraphs(question.text).joinToString("\n>\n") { it.joinToString("\n") { line -> "> $line" } } +
            if (question.cut) "\n> …\n> ${t.moreLabel}: ${email.inquiryUrl}" else ""
        return listOf(
            t.heading,
            "",
            questionLabel(email),
            quoted,
            "",
            t.answerLabel,
            paragraphs(email.answer).joinToString("\n\n") { it.joinToString("\n") },
            "",
            "${t.actionLabel}: ${email.inquiryUrl}",
        ).joinToString("\n") + "\n\n" + MailLayout.textFooter(footer(email), email.language)
    }

    private fun footer(email: InquiryAnsweredEmail) =
        MailFooter.Optional(email.unsubscribe.pageUrl, email.settingsUrl, text(email.language).kindNotice)

    private fun questionLabel(email: InquiryAnsweredEmail): String {
        val t = text(email.language)
        val date = MailLayout.date(email.receivedAt, email.language)
        return "${t.questionLabel} · ${t.kindLabel(email.feedbackKind)} · $date"
    }

    private data class Question(val text: String, val cut: Boolean)

    /** web 문의 창이 붙이는 `\n\n---\n화면: …` 꼬리(web feedback-dialog 와 같은 표식)를 떼고 [QUESTION_MAX] 자로 자릅니다. */
    private fun question(message: String): Question {
        val body = normalize(message).let { m ->
            m.indexOf(AUTO_TAIL).let {
                if (it >=
                    0
                ) {
                    m.substring(0, it)
                } else {
                    m
                }
            }
        }.trim('\n')
        return if (body.length <=
            QUESTION_MAX
        ) {
            Question(body, cut = false)
        } else {
            Question(body.take(QUESTION_MAX).trimEnd(), cut = true)
        }
    }

    private fun normalize(s: String) = s.replace("\r\n", "\n").replace('\r', '\n')

    private fun paragraphs(s: String): List<List<String>> =
        normalize(s).split(BLANK_LINES).map { it.trim('\n') }.filter { it.isNotBlank() }.map { it.split('\n') }

    private fun segments(line: String): List<Segment> {
        val out = mutableListOf<Segment>()
        var at = 0
        URL.findAll(line).forEach { match ->
            val url = match.value.trimEnd(*TRAILING)
            out += Segment(line.substring(at, match.range.first), null)
            out += Segment(url, url)
            at = match.range.first + url.length
        }
        out += Segment(line.substring(at), null)
        return out.filter { it.text.isNotEmpty() }
    }

    data class Segment(val text: String, val href: String?)

    class Text(
        val title: String,
        val heading: String,
        val preheader: String,
        val actionLabel: String,
        val questionLabel: String,
        val answerLabel: String,
        val moreLabel: String,
        val kindNotice: String,
        val kindLabel: (FeedbackKind) -> String,
    )

    companion object {
        const val TEMPLATE = "email/inquiry-answered"
        const val HEADING = "문의에 답변이 등록되었습니다"
        const val PREHEADER = "보내 주신 문의에 HeyMoa 가 답변했습니다."
        const val ACTION_LABEL = "서비스에서 보기"
        const val QUESTION_LABEL = "보내 주신 문의"
        const val ANSWER_LABEL = "HeyMoa 답변"
        const val MORE_LABEL = "서비스에서 전체 보기"

        const val QUESTION_MAX = 600
        private const val AUTO_TAIL = "\n\n---\n화면: "
        private val BLANK_LINES = Regex("""\n[ \t]*\n(?:[ \t]*\n)*""")

        private val URL = Regex("""https?://[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+""")
        private val TRAILING = ".,;:!?)]}」』'\"".toCharArray()
        const val KIND_NOTICE = "보내 주신 문의의 답변을 알려 드리는 HeyMoa 메일입니다."

        private val KO = Text(
            title = "HeyMoa 문의 답변",
            heading = HEADING,
            preheader = PREHEADER,
            actionLabel = ACTION_LABEL,
            questionLabel = QUESTION_LABEL,
            answerLabel = ANSWER_LABEL,
            moreLabel = MORE_LABEL,
            kindNotice = KIND_NOTICE,
            kindLabel = {
                when (it) {
                    FeedbackKind.INCIDENT -> "장애·오류"
                    FeedbackKind.QUESTION -> "사용 문의"
                    FeedbackKind.SUGGESTION -> "기능 제안"
                    FeedbackKind.OTHER -> "기타"
                    FeedbackKind.BILLING -> "결제·환불"
                }
            },
        )

        private val EN = Text(
            title = "HeyMoa inquiry answered",
            heading = "We've answered your inquiry",
            preheader = "HeyMoa has replied to your inquiry.",
            actionLabel = "View in HeyMoa",
            questionLabel = "Your inquiry",
            answerLabel = "HeyMoa's answer",
            moreLabel = "View all in HeyMoa",
            kindNotice = "HeyMoa sends this email when your inquiry is answered.",
            kindLabel = {
                when (it) {
                    FeedbackKind.INCIDENT -> "Bug or error"
                    FeedbackKind.QUESTION -> "Question"
                    FeedbackKind.SUGGESTION -> "Feature request"
                    FeedbackKind.OTHER -> "Other"
                    FeedbackKind.BILLING -> "Billing & refunds"
                }
            },
        )

        fun text(language: Language): Text = when (language) {
            Language.KO -> KO
            Language.EN -> EN
        }
    }
}
