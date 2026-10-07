package com.heymoa.project.application

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.project.domain.ProjectAnalysisOutboxEvent
import org.springframework.stereotype.Component

/** 보관한 프로젝트 분석 요청을 ai 의 큐에 넣는다. ai 는 자리가 날 때 집는다. */
@Component
class ProjectAnalysisRequestedDispatcher(private val messageProducer: MessageProducer) : OutboxDispatcher {
    override val eventType = ProjectAnalysisOutboxEvent.PROJECT_ANALYSIS_REQUESTED.name

    override fun dispatch(event: OutboxEvent) {
        messageProducer.send(ProduceMessageCommand.of(Destination.PROJECT_ANALYSIS, event))
    }
}
