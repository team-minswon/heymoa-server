package com.heymoa.feedback.domain

/** feedback 이 아웃박스로 내보내는 이벤트. */
enum class FeedbackOutboxEvent {
    /** 문의 답변 안내 메일 한 통(APP-1398). 큐 소비자가 문의 id 로 문의·수신자·설정을 다시 읽고 보낸다. */
    INQUIRY_ANSWERED_MAIL_REQUESTED,
}
