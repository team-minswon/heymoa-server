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
 * 문의 답변 안내(APP-1398)의 제목·본문. 중지 회의 메일과 같은 틀(큰 제목·정보 표·버튼)과 선택 메일 푸터다. 답변 본문은 싣지 않고
 * 버튼이 「내 문의」의 그 항목을 연다. 문의 종류 이름은 web 문의 창의 이름과 같다.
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
        val context = MailLayout.context(PREHEADER, ACTION_LABEL, email.inquiryUrl, footer(email)).apply {
            setVariable("feedbackKind", label(email.feedbackKind))
            setVariable("receivedAt", MailLayout.at(email.receivedAt))
            setVariable("answeredAt", MailLayout.at(email.answeredAt))
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: InquiryAnsweredEmail): String = listOf(
        HEADING,
        "",
        "문의 종류: ${label(email.feedbackKind)}",
        "보낸 시각: ${MailLayout.at(email.receivedAt)}",
        "답변한 시각: ${MailLayout.at(email.answeredAt)}",
        "",
        "$ACTION_LABEL: ${email.inquiryUrl}",
    ).joinToString("\n") + "\n\n" + MailLayout.textFooter(footer(email))

    private fun footer(email: InquiryAnsweredEmail) =
        MailFooter.Optional(email.unsubscribe.pageUrl, email.settingsUrl, KIND_NOTICE)

    private fun label(kind: FeedbackKind) = when (kind) {
        FeedbackKind.INCIDENT -> "장애·오류"
        FeedbackKind.QUESTION -> "사용 문의"
        FeedbackKind.SUGGESTION -> "기능 제안"
        FeedbackKind.OTHER -> "기타"
    }

    companion object {
        const val TEMPLATE = "email/inquiry-answered"
        const val HEADING = "문의에 답변이 등록되었습니다"
        const val PREHEADER = "보내 주신 문의에 HeyMoa 가 답변했습니다. 내 문의에서 확인해 주세요."
        const val ACTION_LABEL = "답변 보기"
        const val KIND_NOTICE = "보내 주신 문의의 답변을 알려 드리는 HeyMoa 메일입니다."
    }
}
