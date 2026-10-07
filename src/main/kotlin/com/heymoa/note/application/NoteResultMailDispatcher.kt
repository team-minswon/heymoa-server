package com.heymoa.note.application

import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.stereotype.Component

/** 아웃박스 행 하나를 큐로 보낸다. 메일을 보내는 것은 [NoteResultMailConsumer] 다. */
@Component
class NoteResultMailDispatcher(private val messageProducer: MessageProducer) : OutboxDispatcher {
    override val eventType = NoteOutboxEvent.NOTE_RESULT_MAIL_REQUESTED.name

    override fun dispatch(event: OutboxEvent) {
        messageProducer.send(ProduceMessageCommand.of(Destination.OUTBOUND, event))
    }
}
