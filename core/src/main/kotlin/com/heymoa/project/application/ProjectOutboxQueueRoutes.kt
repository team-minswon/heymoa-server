package com.heymoa.project.application

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import com.heymoa.project.domain.ProjectAnalysisOutboxEvent
import org.springframework.stereotype.Component

@Component
class ProjectOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        ProjectAnalysisOutboxEvent.MEETING_REVIEW_APPROVED.name to Destination.AI,
        NOTE_DELETION_RECONNECTION_REQUESTED to Destination.ANALYSIS,
    ) {
    companion object {
        const val NOTE_DELETION_RECONNECTION_REQUESTED = "NOTE_DELETION_RECONNECTION_REQUESTED"
    }
}
