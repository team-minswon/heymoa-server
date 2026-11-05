package com.heymoa.feedback.application

import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.notification.application.dto.UnsubscribeLinks
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import java.time.Instant

/**
 * 문의 답변 안내 한 통(APP-1398). 원래 문의(APP-1410)와 답변 전문(APP-1404)을 싣는다 — 무엇에 대한 답인지 메일만으로 읽게.
 * 둘 다 발송 직전에 DB 에서 읽은 값이고 아웃박스 봉투에는 문의 id 만 있다. 로그에 이 객체를 찍지 않는다.
 */
data class InquiryAnsweredEmail(
    val feedbackId: String,
    override val to: String,
    val feedbackKind: FeedbackKind,
    val receivedAt: Instant,
    /** 사용자가 보낸 문의 원문(web 이 붙인 화면·환경 꼬리 포함, 최대 1500자) */
    val question: String,
    /** 운영자가 쓴 답변 원문(줄바꿈 포함, 최대 3000자) */
    val answer: String,
    val inquiryUrl: String,
    val unsubscribe: UnsubscribeLinks,
    /** 푸터의 알림 설정 링크(UTM 포함, 식별자 없음) */
    val settingsUrl: String,
    override val language: Language = Language.KO,
) : EmailMessage {
    override val kind get() = MailKind.INQUIRY_ANSWERED
    override val referenceId get() = feedbackId
    override val fromName get() = "HeyMoa"
    override val headers get() = unsubscribe.headers
}
