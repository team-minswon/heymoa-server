package com.heymoa.project.application

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import com.heymoa.project.domain.ProjectAnalysisOutboxEvent
import org.springframework.stereotype.Component

/** 프로젝트가 큐로 넘기는 아웃박스 이벤트. */
@Component
class ProjectOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        // 회의 승인을 ai 에 알린다(APP-1459). ai 가 그 프로젝트의 지식·회의록 색인을 따라잡는다
        ProjectAnalysisOutboxEvent.MEETING_REVIEW_APPROVED.name to Destination.AI,
        NOTE_DELETION_RECONNECTION_REQUESTED to Destination.ANALYSIS,
    ) {
    companion object {
        const val NOTE_DELETION_RECONNECTION_REQUESTED = "NOTE_DELETION_RECONNECTION_REQUESTED"
    }
}
