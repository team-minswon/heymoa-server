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

/**
 * 큐에서 받은 중지 회의 리마인더 봉투 하나. 봉투에는 후속 행 id·노트 id·접수 표식만 있고 나머지는 서비스가 잠근 뒤 다시 읽는다.
 * 던지면 큐가 재배달하고 3번이면 DLQ 로 간다 — DLQ 로 간 행은 접수 틱이 재시도 기한 뒤 `delivery_failed` 로 마감한다.
 */
@Component
class PausedMeetingReminderConsumer(private val send: SendPausedMeetingMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = QueuePausedMeetingMailsService.eventType(FollowupMail.REMINDER).name

    override fun consume(message: OutboxMessage) = send(command(FollowupMail.REMINDER, message))
}

/** 자동 종료 안내 봉투 하나. 리마인더와 같은 서비스가 같은 재확인을 한다. */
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
