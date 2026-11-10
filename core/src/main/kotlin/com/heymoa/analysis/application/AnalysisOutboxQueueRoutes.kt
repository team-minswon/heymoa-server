package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import org.springframework.stereotype.Component

/** 분석이 큐로 넘기는 아웃박스 이벤트. */
@Component
class AnalysisOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        // 보관한 회의 분석 요청을 ai 의 큐에 넣는다. ai 는 자리가 날 때 집는다
        MeetingAnalysisOutboxEvent.MEETING_ANALYSIS_REQUESTED.name to Destination.ANALYSIS,
    )
