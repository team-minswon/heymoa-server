package com.heymoa.feedback.application

import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.notification.application.dto.UnsubscribeLinks
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.MailKind
import java.time.Instant

/**
 * 문의 답변 안내 한 통(APP-1398). 답변 전문을 싣는다(APP-1404) — 메일만으로 답을 읽게. 원래 문의 내용은 싣지 않고 종류·보낸 날짜로
 * 어느 문의인지 알아보게 한다. 답변은 발송 직전에 DB 에서 읽은 값이고 아웃박스 봉투에는 문의 id 만 있다. 로그에 이 객체를 찍지 않는다.
 */
data class InquiryAnsweredEmail(
    val feedbackId: String,
    override val to: String,
    val feedbackKind: FeedbackKind,
    val receivedAt: Instant,
    /** 운영자가 쓴 답변 원문(줄바꿈 포함, 최대 3000자) */
    val answer: String,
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
