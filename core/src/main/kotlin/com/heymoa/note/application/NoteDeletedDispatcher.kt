package com.heymoa.note.application

import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.stereotype.Component

/** 지운 노트를 ai 에 알린다. ai 가 자기 행을 지운다. */
@Component
class NoteDeletedDispatcher(private val messageProducer: MessageProducer) : OutboxDispatcher {
    override val eventType = NoteOutboxEvent.NOTE_DELETED.name

    override fun dispatch(event: OutboxEvent) {
        messageProducer.send(ProduceMessageCommand.of(Destination.AI, event))
    }
}
