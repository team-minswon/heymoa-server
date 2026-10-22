package com.heymoa.feedback.application

import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.notification.application.dto.UnsubscribeLinks
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.MailKind
import java.time.Instant

/**
 * 문의 답변 안내 한 통(APP-1398). 답변 본문은 싣지 않는다 — 버튼이 「내 문의」의 그 항목을 연다. 문의 종류·접수 시각으로 어느 문의인지
 * 알아보게 한다.
 */
data class InquiryAnsweredEmail(
    val feedbackId: String,
    override val to: String,
    val feedbackKind: FeedbackKind,
    val receivedAt: Instant,
    val answeredAt: Instant,
    val inquiryUrl: String,
    val unsubscribe: UnsubscribeLinks,
    /** 푸터의 알림 설정 링크(UTM 포함, 식별자 없음) */
    val settingsUrl: String,
) : EmailMessage {
    override val kind get() = MailKind.INQUIRY_ANSWERED
    override val referenceId get() = feedbackId
    override val fromName get() = "HeyMoa"
    override val headers get() = unsubscribe.headers
}
