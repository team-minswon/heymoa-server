package com.heymoa.feedback.infra.email

import com.heymoa.feedback.application.InquiryAnsweredEmail
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine

/**
 * 문의 답변 안내(APP-1398)의 제목·본문. 같은 틀(큰 제목·강조 상자·버튼)과 선택 메일 푸터다. 답변 전문을 줄바꿈 그대로 싣고(APP-1404)
 * 원래 문의 내용은 싣지 않는다 — 종류·보낸 날짜 한 줄로 어느 문의인지 알린다. 버튼은 「내 문의」의 그 항목을 연다.
 * 문의 종류 이름은 web 문의 창의 이름과 같다.
 */
@Component
class InquiryAnsweredEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.INQUIRY_ANSWERED

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is InquiryAnsweredEmail) { "문의 답변 안내가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(), html(email), text(email))
    }

    fun subject() = "${MailLayout.SUBJECT_PREFIX}$HEADING"

    fun html(email: InquiryAnsweredEmail): String {
        val context = MailLayout.context(PREHEADER, ACTION_LABEL, email.inquiryUrl, footer(email), NO_REPLY).apply {
            setVariable("inquiryLine", inquiryLine(email))
            setVariable("answerLines", answerLines(email.answer).map(::segments))
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: InquiryAnsweredEmail): String = listOf(
        HEADING,
        "",
        inquiryLine(email),
        "",
        answerLines(email.answer).joinToString("\n"),
        "",
        "$ACTION_LABEL: ${email.inquiryUrl}",
        NO_REPLY,
    ).joinToString("\n") + "\n\n" + MailLayout.textFooter(footer(email))

    private fun footer(email: InquiryAnsweredEmail) =
        MailFooter.Optional(email.unsubscribe.pageUrl, email.settingsUrl, KIND_NOTICE)

    /** 「보내 주신 문의(사용 문의, 10월 20일(화))」. 날짜는 [MailLayout.at] 의 날짜 부분이다 */
    private fun inquiryLine(email: InquiryAnsweredEmail): String {
        val date = MailLayout.at(email.receivedAt).substringBefore(") ") + ")"
        return "보내 주신 문의(${label(email.feedbackKind)}, $date)"
    }

    /** CRLF·CR 을 LF 로 맞춰 줄로 나눈다. 앞뒤 빈 줄은 떼고 가운데 빈 줄은 남긴다 */
    private fun answerLines(answer: String) = answer.replace("\r\n", "\n").replace('\r', '\n').trim('\n').split('\n')

    /**
     * 한 줄을 글자 조각과 링크 조각으로 나눈다. http·https 주소만 링크로 만들고 끝 문장부호는 링크에서 뺀다. 이스케이프는 템플릿의
     * th:text·th:href 가 조각마다 한다 — 여기서 HTML 을 만들지 않는다.
     */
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

    /** 템플릿이 읽는 답변 한 조각. [href] 가 있으면 링크다. */
    data class Segment(val text: String, val href: String?)

    private fun label(kind: FeedbackKind) = when (kind) {
        FeedbackKind.INCIDENT -> "장애·오류"
        FeedbackKind.QUESTION -> "사용 문의"
        FeedbackKind.SUGGESTION -> "기능 제안"
        FeedbackKind.OTHER -> "기타"
    }

    companion object {
        const val TEMPLATE = "email/inquiry-answered"
        const val HEADING = "문의에 답변이 등록되었습니다"
        const val PREHEADER = "보내 주신 문의에 HeyMoa 가 답변했습니다."
        const val ACTION_LABEL = "서비스에서 보기"
        const val NO_REPLY = "더 궁금한 점은 이 메일에 답장하지 말고 서비스의 문의하기로 남겨 주세요."

        /** RFC 3986 문자만 주소로 본다 — 주소 바로 뒤에 붙은 한글(「…/privacy에서」)이 링크에 끼지 않게 */
        // ponytail: 괄호 짝을 보지 않는다 — `)` 로 끝나는 주소는 `)` 가 빠진다. 그런 주소가 답변에 들어오면 짝 검사를 더한다
        private val URL = Regex("""https?://[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+""")
        private val TRAILING = ".,;:!?)]}」』'\"".toCharArray()
        const val KIND_NOTICE = "보내 주신 문의의 답변을 알려 드리는 HeyMoa 메일입니다."
    }
}
