package com.heymoa.project.application

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.project.domain.ProjectAnalysisOutboxEvent
import org.springframework.stereotype.Component

/** 회의 승인을 ai 에 알린다(APP-1459). ai 가 그 프로젝트의 지식·회의록 색인을 따라잡는다. */
@Component
class MeetingReviewApprovedDispatcher(private val messageProducer: MessageProducer) : OutboxDispatcher {
    override val eventType = ProjectAnalysisOutboxEvent.MEETING_REVIEW_APPROVED.name

    override fun dispatch(event: OutboxEvent) {
        messageProducer.send(ProduceMessageCommand.of(Destination.AI, event))
    }
}
