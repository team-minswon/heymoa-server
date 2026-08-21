package com.heymoa.note.presentation.ws

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.asyncapi.AsyncApiContract
import org.junit.jupiter.api.Test

class NoteTopicWebSocketDocsTest {
    private val objectMapper = jacksonObjectMapper()
    private val contract = AsyncApiContract.load()

    @Test
    fun `실제 노트 토픽 DTO 직렬화가 AsyncAPI message schema와 일치한다`() {
        noteTopicMessages().forEach { (name, message) ->
            contract.assertJsonMessage(name, objectMapper.writeValueAsString(message))
        }
    }

    @Test
    fun `노트 토픽의 모든 JSON example이 자기 schema와 일치한다`() {
        noteTopicMessages().forEach { (name) ->
            contract.assertJsonMessage(name, objectMapper.writeValueAsString(contract.messageExample(name)))
        }
    }

    @Test
    fun `노트 토픽 destination이 실제 발행 경로와 일치한다`() {
        contract.assertChannelAddress("noteTopic", "/topic/notes/{noteId}")
    }

    private fun noteTopicMessages(): List<Pair<String, NoteTopicMessage>> = listOf(
        "NoteTranscriptPartialEvent" to NoteTopicMessage.TranscriptPartial(
            transcriptionSessionId = DocsFixtures.SESSION_ID,
            utteranceId = DocsFixtures.SEGMENT_ID,
            confirmedText = "오늘 회의에서는",
            pendingText = " 온보딩",
        ),
        "NoteTranscriptFinalEvent" to NoteTopicMessage.TranscriptFinal(
            transcriptionSessionId = DocsFixtures.SESSION_ID,
            segmentId = DocsFixtures.SEGMENT_ID,
            utteranceId = DocsFixtures.NOTE_ID,
            sequence = 1,
            text = "오늘 회의에서는 출시 일정을 논의했습니다.",
            startedAtMs = 0,
            endedAtMs = 8_230,
        ),
        "NoteMeetingStartedEvent" to NoteTopicMessage.MeetingStarted(),
        "NoteMeetingEndedEvent" to NoteTopicMessage.MeetingEnded(),
        "NoteRecordingStartedEvent" to NoteTopicMessage.RecordingStarted(
            transcriptionSessionId = DocsFixtures.SESSION_ID,
        ),
        "NoteRecordingStoppedEvent" to NoteTopicMessage.RecordingStopped(
            transcriptionSessionId = DocsFixtures.SESSION_ID,
        ),
        "NoteChatTokenEvent" to NoteTopicMessage.ChatToken(delta = "안녕하세요"),
        "NoteChatMessageEndEvent" to NoteTopicMessage.ChatMessageEnd(
            messageId = DocsFixtures.SEGMENT_ID,
            content = "안녕하세요",
        ),
        "NoteChatLockEvent" to NoteTopicMessage.ChatLock(
            chatId = DocsFixtures.NOTE_ID,
            locked = false,
            lockedByUserId = null,
        ),
    )
}
