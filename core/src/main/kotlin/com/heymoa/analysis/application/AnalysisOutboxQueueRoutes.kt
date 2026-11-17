package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import org.springframework.stereotype.Component

@Component
class AnalysisOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        MeetingAnalysisOutboxEvent.MEETING_ANALYSIS_REQUESTED.name to Destination.ANALYSIS,
    )
