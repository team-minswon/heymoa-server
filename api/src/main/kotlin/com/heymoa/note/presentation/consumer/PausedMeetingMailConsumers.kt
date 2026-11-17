package com.heymoa.note.presentation.consumer

import com.heymoa.note.application.QueuePausedMeetingMailsService
import com.heymoa.note.application.SendPausedMeetingMailCommand
import com.heymoa.note.application.SendPausedMeetingMailService
import com.heymoa.note.domain.FollowupMail
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class PausedMeetingReminderConsumer(private val send: SendPausedMeetingMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = QueuePausedMeetingMailsService.eventType(FollowupMail.REMINDER).name

    override fun consume(message: OutboxMessage) = send(command(FollowupMail.REMINDER, message))
}

@Component
class MeetingAutoEndNoticeConsumer(private val send: SendPausedMeetingMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = QueuePausedMeetingMailsService.eventType(FollowupMail.NOTICE).name

    override fun consume(message: OutboxMessage) = send(command(FollowupMail.NOTICE, message))
}

private fun command(kind: FollowupMail, message: OutboxMessage) = SendPausedMeetingMailCommand(
    kind = kind,
    followupId = message.aggregateId,
    noteId = requireNotNull(message.payload[QueuePausedMeetingMailsService.NOTE_ID] as String?),
    queuedAt = Instant.parse(requireNotNull(message.payload[QueuePausedMeetingMailsService.QUEUED_AT] as String?)),
    eventId = message.eventId,
)
