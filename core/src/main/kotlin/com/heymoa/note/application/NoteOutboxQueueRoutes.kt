package com.heymoa.note.application

import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import org.springframework.stereotype.Component

@Component
class NoteOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        NoteOutboxEvent.NOTE_DELETED.name to Destination.AI,
        NoteOutboxEvent.NOTE_RESULT_MAIL_REQUESTED.name to Destination.OUTBOUND,
        NoteOutboxEvent.NOTE_SHARE_MAIL_REQUESTED.name to Destination.OUTBOUND,
        NoteOutboxEvent.PAUSED_MEETING_REMINDER_REQUESTED.name to Destination.OUTBOUND,
        NoteOutboxEvent.MEETING_AUTO_END_NOTICE_REQUESTED.name to Destination.OUTBOUND,
    )
