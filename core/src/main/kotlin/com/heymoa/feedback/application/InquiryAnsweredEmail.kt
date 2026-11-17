package com.heymoa.feedback.application

import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.notification.application.dto.UnsubscribeLinks
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import java.time.Instant

data class InquiryAnsweredEmail(
    val feedbackId: String,
    override val to: String,
    val feedbackKind: FeedbackKind,
    val receivedAt: Instant,
    val question: String,
    val answer: String,
    val inquiryUrl: String,
    val unsubscribe: UnsubscribeLinks,
    val settingsUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.INQUIRY_ANSWERED
    override val referenceId get() = feedbackId
    override val fromName get() = "HeyMoa"
    override val headers get() = unsubscribe.headers
}
