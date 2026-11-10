package com.heymoa.note.application

import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import org.springframework.stereotype.Component

/** 노트가 큐로 넘기는 아웃박스 이벤트. 메일을 만들어 보내는 것은 api 모듈의 큐 소비자다. */
@Component
class NoteOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        // 지운 노트를 ai 에 알린다. ai 가 자기 행을 지운다
        NoteOutboxEvent.NOTE_DELETED.name to Destination.AI,
        // 회의 결과 메일(`NoteResultMailConsumer`)
        NoteOutboxEvent.NOTE_RESULT_MAIL_REQUESTED.name to Destination.OUTBOUND,
        // 회의록 공유 메일(`NoteShareMailConsumer`)
        NoteOutboxEvent.NOTE_SHARE_MAIL_REQUESTED.name to Destination.OUTBOUND,
        // 멈춘 회의 리마인더
        NoteOutboxEvent.PAUSED_MEETING_REMINDER_REQUESTED.name to Destination.OUTBOUND,
        // 자동 종료 안내
        NoteOutboxEvent.MEETING_AUTO_END_NOTICE_REQUESTED.name to Destination.OUTBOUND,
    )
