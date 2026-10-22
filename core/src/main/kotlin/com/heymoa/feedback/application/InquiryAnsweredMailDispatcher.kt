package com.heymoa.feedback.application

import com.heymoa.feedback.domain.FeedbackOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.stereotype.Component

/** 문의 답변 메일 아웃박스 행을 큐로 보낸다. 메일을 만드는 것은 api 모듈의 큐 소비자다. */
@Component
class InquiryAnsweredMailDispatcher(private val messageProducer: MessageProducer) : OutboxDispatcher {
    override val eventType = FeedbackOutboxEvent.INQUIRY_ANSWERED_MAIL_REQUESTED.name

    override fun dispatch(event: OutboxEvent) {
        messageProducer.send(ProduceMessageCommand.of(Destination.OUTBOUND, event))
    }
}
