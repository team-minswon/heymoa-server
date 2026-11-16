package com.heymoa.billing.infra.email

import com.heymoa.billing.application.PaymentCompletedEmail
import com.heymoa.billing.application.PaymentDeclinedEmail
import com.heymoa.billing.application.PaymentNotApprovedEmail
import com.heymoa.billing.application.PaymentRefundedEmail
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine
import java.time.Instant

/** 결제 완료 안내(APP-1560)의 제목·본문. 필수 메일 푸터이고 버튼은 그 워크스페이스의 결제 관리 화면이다. 문구는 [BillingMailText] 다. */
@Component
class PaymentCompletedEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.PAYMENT_COMPLETED

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is PaymentCompletedEmail) { "결제 완료 안내가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email.language), html(email), text(email))
    }

    fun subject(language: Language = Language.KO) =
        "${MailLayout.SUBJECT_PREFIX}${BillingMailText.completed(language).heading}"

    fun html(email: PaymentCompletedEmail): String {
        val t = BillingMailText.completed(email.language)
        val context = MailLayout.context(
            t.preheader,
            t.actionLabel,
            email.billingUrl,
            MailFooter.Required,
            language = email.language,
        ).apply {
            setVariable("t", t)
            setVariable("testNotice", t.testNotice.takeIf { email.testPayment })
            setVariable("workspaceName", email.workspaceName)
            setVariable("productName", email.productName)
            setVariable("amount", t.amount(email.amountKrw))
            setVariable("paidAt", MailLayout.at(email.paidAt, email.language))
            setVariable("period", period(email))
            setVariable("nextChargeAt", email.nextChargeAt?.let { MailLayout.date(it, email.language) })
            setVariable("card", email.cardLabel)
            setVariable("receiptUrl", email.receiptUrl)
            setVariable("termsUrl", email.termsUrl)
            setVariable("seller", BillingMailText.seller(email.language))
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: PaymentCompletedEmail): String {
        val t = BillingMailText.completed(email.language)
        val rows = listOfNotNull(
            "${t.workspaceLabel}: ${email.workspaceName}",
            "${t.productLabel}: ${email.productName}",
            "${t.amountLabel}: ${t.amount(email.amountKrw)}",
            "${t.paidAtLabel}: ${MailLayout.at(email.paidAt, email.language)}",
            "${t.periodLabel}: ${period(email)}",
            email.nextChargeAt?.let { "${t.nextChargeLabel}: ${MailLayout.date(it, email.language)}" },
            email.cardLabel?.let { "${t.cardLabel}: $it" },
        )
        return (
            listOfNotNull(t.heading, "", t.testNotice.takeIf { email.testPayment }) + rows +
                listOfNotNull(
                    email.receiptUrl?.let { "${t.receiptLabel}: $it" },
                    "",
                    "${t.termsLabel}: ${email.termsUrl}",
                    email.nextChargeAt?.let { t.autoRenew.joinToString(" ") },
                    "",
                    "${t.actionLabel}: ${email.billingUrl}",
                    BillingMailText.sellerText(email.language),
                )
            ).joinToString("\n") + "\n\n" + MailLayout.textFooter(MailFooter.Required, email.language)
    }

    private fun period(email: PaymentCompletedEmail) =
        "${MailLayout.date(email.period.start, email.language)} ~ ${MailLayout.date(email.period.end, email.language)}"

    companion object {
        const val TEMPLATE = "email/payment-completed"
    }
}

/** 환불 완료 안내(APP-1560)의 제목·본문. 필수 메일 푸터이고 버튼은 결제 관리 화면이다. 문구는 [BillingMailText] 다. */
@Component
class PaymentRefundedEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.PAYMENT_REFUNDED

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is PaymentRefundedEmail) { "환불 완료 안내가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email.language), html(email), text(email))
    }

    fun subject(language: Language = Language.KO) =
        "${MailLayout.SUBJECT_PREFIX}${BillingMailText.refunded(language).heading}"

    fun html(email: PaymentRefundedEmail): String {
        val t = BillingMailText.refunded(email.language)
        val context = MailLayout.context(
            t.preheader,
            t.actionLabel,
            email.billingUrl,
            MailFooter.Required,
            language = email.language,
        ).apply {
            setVariable("t", t)
            setVariable("testNotice", t.testNotice.takeIf { email.testPayment })
            setVariable("workspaceName", email.workspaceName)
            setVariable("amount", t.amount(email.amountKrw))
            setVariable("refundedAt", at(email.refundedAt, email))
            setVariable("paidAt", email.paidAt?.let { at(it, email) })
            setVariable("outcome", outcome(email))
            setVariable("seller", BillingMailText.seller(email.language))
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: PaymentRefundedEmail): String {
        val t = BillingMailText.refunded(email.language)
        return listOfNotNull(
            t.heading,
            "",
            t.testNotice.takeIf { email.testPayment },
            "${t.workspaceLabel}: ${email.workspaceName}",
            "${t.amountLabel}: ${t.amount(email.amountKrw)}",
            "${t.refundedAtLabel}: ${at(email.refundedAt, email)}",
            email.paidAt?.let { "${t.paidAtLabel}: ${at(it, email)}" },
            "",
            outcome(email),
            t.cardDelay,
            "",
            "${t.actionLabel}: ${email.billingUrl}",
            BillingMailText.sellerText(email.language),
        ).joinToString("\n") + "\n\n" + MailLayout.textFooter(MailFooter.Required, email.language)
    }

    private fun at(instant: Instant, email: PaymentRefundedEmail) = MailLayout.at(instant, email.language)

    private fun outcome(email: PaymentRefundedEmail): String? {
        val t = BillingMailText.refunded(email.language)
        return when (email.outcome) {
            PaymentRefundedEmail.Outcome.PRO_ENDED -> t.proEnded
            PaymentRefundedEmail.Outcome.AUTO_CANCELED -> t.autoCanceled
            null -> null
        }
    }

    companion object {
        const val TEMPLATE = "email/payment-refunded"
    }
}

/**
 * 결제 미승인 안내(APP-1600)의 제목·본문. 필수 메일 푸터이고 버튼은 결제 관리 화면이다(요금제 탭만 여는 web 주소가 없다). 문구는 [BillingMailText] 다.
 */
@Component
class PaymentNotApprovedEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.PAYMENT_NOT_APPROVED

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is PaymentNotApprovedEmail) { "결제 미승인 안내가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email.language), html(email), text(email))
    }

    fun subject(language: Language = Language.KO) =
        "${MailLayout.SUBJECT_PREFIX}${BillingMailText.notApproved(language).heading}"

    fun html(email: PaymentNotApprovedEmail): String {
        val t = BillingMailText.notApproved(email.language)
        val context = MailLayout.context(
            t.preheader,
            t.actionLabel,
            email.billingUrl,
            MailFooter.Required,
            language = email.language,
        ).apply {
            setVariable("t", t)
            setVariable("testNotice", t.testNotice.takeIf { email.testPayment })
            setVariable("workspaceName", email.workspaceName)
            setVariable("productName", email.productName)
            setVariable("amount", t.amount(email.amountKrw))
            setVariable("seller", BillingMailText.seller(email.language))
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: PaymentNotApprovedEmail): String {
        val t = BillingMailText.notApproved(email.language)
        return (
            listOfNotNull(
                t.heading,
                "",
                t.testNotice.takeIf { email.testPayment },
                "${t.workspaceLabel}: ${email.workspaceName}",
                "${t.productLabel}: ${email.productName}",
                "${t.amountLabel}: ${t.amount(email.amountKrw)}",
                "",
            ) + t.paragraphs +
                listOf("", "${t.actionLabel}: ${email.billingUrl}", BillingMailText.sellerText(email.language))
            ).joinToString("\n") + "\n\n" + MailLayout.textFooter(MailFooter.Required, email.language)
    }

    companion object {
        const val TEMPLATE = "email/payment-not-approved"
    }
}

/** 갱신 미승인·카드 재등록 안내(APP-1623)의 제목·본문. 필수 메일 푸터이고 버튼은 그 공간의 요금제 탭이다. 문구는 [BillingMailText] 다. */
@Component
class PaymentDeclinedEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.PAYMENT_DECLINED

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is PaymentDeclinedEmail) { "갱신 미승인 안내가 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email.language), html(email), text(email))
    }

    fun subject(language: Language = Language.KO) =
        "${MailLayout.SUBJECT_PREFIX}${BillingMailText.declined(language).heading}"

    fun html(email: PaymentDeclinedEmail): String {
        val t = BillingMailText.declined(email.language)
        val deadline = MailLayout.at(email.graceEndsAt, email.language)
        val context = MailLayout.context(
            t.preheader,
            t.actionLabel,
            email.billingUrl,
            MailFooter.Required,
            language = email.language,
        ).apply {
            setVariable("t", t)
            setVariable("testNotice", t.testNotice.takeIf { email.testPayment })
            setVariable("workspaceName", email.workspaceName)
            setVariable("amount", t.amount(email.amountKrw))
            setVariable("deadline", deadline)
            setVariable("paragraphs", t.paragraphs(deadline, email.autoRetry))
            setVariable("seller", BillingMailText.seller(email.language))
        }
        return templateEngine.process(TEMPLATE, context).trim()
    }

    fun text(email: PaymentDeclinedEmail): String {
        val t = BillingMailText.declined(email.language)
        val deadline = MailLayout.at(email.graceEndsAt, email.language)
        return (
            listOfNotNull(
                t.heading,
                "",
                t.testNotice.takeIf { email.testPayment },
                "${t.workspaceLabel}: ${email.workspaceName}",
                "${t.amountLabel}: ${t.amount(email.amountKrw)}",
                "${t.deadlineLabel}: $deadline",
                "",
            ) + t.paragraphs(deadline, email.autoRetry) +
                listOf("", "${t.actionLabel}: ${email.billingUrl}", BillingMailText.sellerText(email.language))
            ).joinToString("\n") + "\n\n" + MailLayout.textFooter(MailFooter.Required, email.language)
    }

    companion object {
        const val TEMPLATE = "email/payment-declined"
    }
}
