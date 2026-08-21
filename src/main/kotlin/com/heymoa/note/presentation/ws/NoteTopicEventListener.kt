package com.heymoa.note.presentation.ws

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.note.application.event.NoteChatLockEvent
import com.heymoa.note.application.event.NoteChatStreamEvent
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteMeetingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.application.event.NoteTopicEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import org.slf4j.LoggerFactory
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

@Component
class NoteTopicEventListener(
    private val messagingTemplate: SimpMessagingTemplate,
    private val mapper: NoteTopicMessageMapper,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun publish(event: NoteTopicEvent) {
        runCatching {
            messagingTemplate.convertAndSend("/topic/notes/${event.noteId}", mapper.from(event))
        }.onFailure {
            log.warn("노트 토픽 발행 실패: noteId={}, event={}", event.noteId, event.javaClass.simpleName, it)
        }
    }
}

@Component
class NoteTopicMessageMapper(private val objectMapper: ObjectMapper) {
    fun from(event: NoteTopicEvent): NoteTopicMessage = when (event) {
        is NoteTranscriptPartialEvent -> NoteTopicMessage.TranscriptPartial(
            transcriptionSessionId = event.transcriptionSessionId,
            utteranceId = event.utteranceId,
            confirmedText = event.confirmedText,
            pendingText = event.pendingText,
        )

        is NoteTranscriptFinalEvent -> NoteTopicMessage.TranscriptFinal(
            transcriptionSessionId = event.transcriptionSessionId,
            segmentId = event.segmentId,
            utteranceId = event.utteranceId,
            sequence = event.sequence,
            text = event.text,
            startedAtMs = event.startedAtMs,
            endedAtMs = event.endedAtMs,
        )

        is NoteMeetingStartedEvent -> NoteTopicMessage.MeetingStarted()

        is NoteMeetingEndedEvent -> NoteTopicMessage.MeetingEnded()

        is NoteRecordingStartedEvent -> NoteTopicMessage.RecordingStarted(
            transcriptionSessionId = event.transcriptionSessionId,
        )

        is NoteRecordingStoppedEvent -> NoteTopicMessage.RecordingStopped(
            transcriptionSessionId = event.transcriptionSessionId,
        )

        is NoteChatStreamEvent -> when (event.name) {
            "token" -> objectMapper.readValue(event.data, ChatTokenPayload::class.java)
                .let { NoteTopicMessage.ChatToken(delta = it.delta) }

            "message_end" -> objectMapper.readValue(event.data, ChatMessageEndPayload::class.java)
                .let { NoteTopicMessage.ChatMessageEnd(messageId = it.messageId, content = it.content) }

            else -> error("지원하지 않는 노트 챗 토픽 이벤트입니다: ${event.name}")
        }

        is NoteChatLockEvent -> NoteTopicMessage.ChatLock(
            chatId = event.chatId,
            locked = event.lockedByUserId != null,
            lockedByUserId = event.lockedByUserId,
        )

        else -> error("지원하지 않는 노트 토픽 이벤트입니다: ${event.javaClass.simpleName}")
    }

    private data class ChatTokenPayload(val delta: String)

    private data class ChatMessageEndPayload(val messageId: String, val content: String)
}
