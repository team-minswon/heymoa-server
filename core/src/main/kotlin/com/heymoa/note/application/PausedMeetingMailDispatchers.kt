package com.heymoa.note.application

import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.stereotype.Component

/** 리마인더 아웃박스 행을 큐로 보낸다. 메일을 만드는 것은 api 모듈의 큐 소비자다. */
@Component
class PausedMeetingReminderDispatcher(private val messageProducer: MessageProducer) : OutboxDispatcher {
    override val eventType = NoteOutboxEvent.PAUSED_MEETING_REMINDER_REQUESTED.name

    override fun dispatch(event: OutboxEvent) {
        messageProducer.send(ProduceMessageCommand.of(Destination.OUTBOUND, event))
    }
}

/** 자동 종료 안내 아웃박스 행을 큐로 보낸다. */
@Component
class MeetingAutoEndNoticeDispatcher(private val messageProducer: MessageProducer) : OutboxDispatcher {
    override val eventType = NoteOutboxEvent.MEETING_AUTO_END_NOTICE_REQUESTED.name

    override fun dispatch(event: OutboxEvent) {
        messageProducer.send(ProduceMessageCommand.of(Destination.OUTBOUND, event))
    }
}
