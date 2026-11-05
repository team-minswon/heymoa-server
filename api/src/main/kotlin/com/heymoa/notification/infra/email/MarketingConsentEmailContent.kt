package com.heymoa.notification.infra.email

import com.heymoa.notification.application.MarketingConsentEmail
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine

/**
 * 광고성 정보 수신 동의·철회 확인(APP-1392)의 제목·본문. 무엇에 동의·거부했는지, 일시, 바꾸는 곳을 싣는다. 광고가 아니라 `(광고)` 를
 * 붙이지 않고 필수 메일 푸터다. 버튼은 설정 > 알림을 연다.
 * 문구는 메일 언어마다 한 벌이다([Text], APP-1509).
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
        val t = text(email.language)
        val context = MailLayout.context(
            heading(email),
            t.actionLabel,
            email.settingsUrl,
            MailFooter.Required,
            language = email.language,
        ).apply {
            setVariable("t", t)
            setVariable("heading", heading(email))
            setVariable("changedAt", MailLayout.at(email.changedAt, email.language))
            setVariable("result", result(email))
            setVariable("howToChange", t.howToChange)
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: MarketingConsentEmail): String {
        val t = text(email.language)
        return listOf(
            heading(email),
            "",
            "${t.resultLabel}: ${result(email)}",
            "${t.changedAtLabel}: ${MailLayout.at(email.changedAt, email.language)}",
            "",
            t.howToChange,
            "",
            "${t.actionLabel}: ${email.settingsUrl}",
        ).joinToString("\n") + "\n\n" + MailLayout.textFooter(MailFooter.Required, email.language)
    }

    private fun heading(email: MarketingConsentEmail) =
        text(email.language).let { if (email.agreed) it.agreedHeading else it.refusedHeading }

    private fun result(email: MarketingConsentEmail) =
        text(email.language).let { if (email.agreed) it.agreed else it.refused }

    /** 동의 확인 문구 한 벌. */
    class Text(
        val title: String,
        val agreedHeading: String,
        val refusedHeading: String,
        val agreed: String,
        val refused: String,
        val resultLabel: String,
        val changedAtLabel: String,
        val howToChange: String,
        val actionLabel: String,
    )

    companion object {
        const val TEMPLATE = "email/marketing-consent-changed"
        const val SUBJECT = "HeyMoa 제품 소식·혜택 메일"
        const val HOW_TO_CHANGE = "설정 > 알림의 「제품 소식·혜택」에서 언제든 바꿀 수 있습니다."
        const val ACTION_LABEL = "알림 설정 열기"

        private val KO = Text(
            title = "HeyMoa 제품 소식·혜택 메일 수신 설정",
            agreedHeading = "$SUBJECT 수신에 동의하셨습니다",
            refusedHeading = "$SUBJECT 수신을 거부하셨습니다",
            agreed = "수신 동의",
            refused = "수신 거부",
            resultLabel = "처리 내용",
            changedAtLabel = "처리 일시",
            howToChange = HOW_TO_CHANGE,
            actionLabel = ACTION_LABEL,
        )

        private val EN = Text(
            title = "HeyMoa product news and offers emails",
            agreedHeading = "You've subscribed to HeyMoa product news and offers",
            refusedHeading = "You've unsubscribed from HeyMoa product news and offers",
            agreed = "Subscribed",
            refused = "Unsubscribed",
            resultLabel = "Change",
            changedAtLabel = "Changed at",
            howToChange = "You can change this anytime under Settings > Notifications > Product news and offers.",
            actionLabel = "Open notification settings",
        )

        fun text(language: Language): Text = when (language) {
            Language.KO -> KO
            Language.EN -> EN
        }
    }
}
