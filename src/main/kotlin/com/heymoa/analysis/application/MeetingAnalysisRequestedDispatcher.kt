package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.stereotype.Component

/** 보관한 회의 분석 요청을 ai 의 큐에 넣는다. ai 는 자리가 날 때 집는다. */
@Component
class MeetingAnalysisRequestedDispatcher(private val messageProducer: MessageProducer) : OutboxDispatcher {
    override val eventType = MeetingAnalysisOutboxEvent.MEETING_ANALYSIS_REQUESTED.name

    override fun dispatch(event: OutboxEvent) {
        messageProducer.send(ProduceMessageCommand.of(Destination.ANALYSIS, event))
    }
}
