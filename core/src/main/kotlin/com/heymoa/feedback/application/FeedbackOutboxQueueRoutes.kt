package com.heymoa.feedback.application

import com.heymoa.feedback.domain.FeedbackOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import org.springframework.stereotype.Component

/** 문의가 큐로 넘기는 아웃박스 이벤트. */
@Component
class FeedbackOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        // 문의 답변 메일. 메일을 만드는 것은 api 모듈의 큐 소비자다
        FeedbackOutboxEvent.INQUIRY_ANSWERED_MAIL_REQUESTED.name to Destination.OUTBOUND,
    )
