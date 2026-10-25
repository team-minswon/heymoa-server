package com.heymoa.notification.infra.email

import com.heymoa.notification.application.MarketingConsentEmail
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine

/**
 * 광고성 정보 수신 동의·철회 확인(APP-1392)의 제목·본문. 무엇에 동의·거부했는지, 일시, 바꾸는 곳을 싣는다. 광고가 아니라 `(광고)` 를
 * 붙이지 않고 필수 메일 푸터다. 버튼은 설정 > 알림을 연다.
 */
@Component
class MarketingConsentEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.MARKETING_CONSENT_CHANGED

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is MarketingConsentEmail) { "광고성 정보 수신 동의 확인이 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email), html(email), text(email))
    }

    fun subject(email: MarketingConsentEmail) = "${MailLayout.SUBJECT_PREFIX}${heading(email)}"

    fun html(email: MarketingConsentEmail): String {
        val context = MailLayout.context(heading(email), ACTION_LABEL, email.settingsUrl, MailFooter.Required).apply {
            setVariable("heading", heading(email))
            setVariable("changedAt", MailLayout.at(email.changedAt))
            setVariable("result", result(email))
            setVariable("howToChange", HOW_TO_CHANGE)
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: MarketingConsentEmail): String = listOf(
        heading(email),
        "",
        "처리 내용: ${result(email)}",
        "처리 일시: ${MailLayout.at(email.changedAt)}",
        "",
        HOW_TO_CHANGE,
        "",
        "$ACTION_LABEL: ${email.settingsUrl}",
    ).joinToString("\n") + "\n\n" + MailLayout.textFooter(MailFooter.Required)

    private fun heading(email: MarketingConsentEmail) =
        if (email.agreed) "$SUBJECT 수신에 동의하셨습니다" else "$SUBJECT 수신을 거부하셨습니다"

    private fun result(email: MarketingConsentEmail) = if (email.agreed) "수신 동의" else "수신 거부"

    companion object {
        const val TEMPLATE = "email/marketing-consent-changed"
        const val SUBJECT = "HeyMoa 제품 소식·혜택 메일"
        const val HOW_TO_CHANGE = "설정 > 알림의 「제품 소식·혜택」에서 언제든 바꿀 수 있습니다."
        const val ACTION_LABEL = "알림 설정 열기"
    }
}
