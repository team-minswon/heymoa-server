package com.heymoa.transcription.presentation.ws

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.asyncapi.AsyncApiContract
import com.heymoa.transcription.presentation.ws.dto.TranscriptionClientMessage
import com.heymoa.transcription.presentation.ws.dto.TranscriptionClientMessageType
import com.heymoa.transcription.presentation.ws.dto.TranscriptionErrorCode
import com.heymoa.transcription.presentation.ws.dto.TranscriptionServerMessage
import com.heymoa.transcription.presentation.ws.dto.TranscriptionServerMessageType
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class TranscriptionWebSocketDocsTest {
    private val objectMapper = jacksonObjectMapper()
    private val contract = AsyncApiContract.load()

    @Test
    fun `실제 WebSocket DTO 직렬화가 AsyncAPI message schema와 일치한다`() {
        val messages = listOf(
            "CommitCommand" to TranscriptionClientMessage(TranscriptionClientMessageType.COMMIT),
            "StopCommand" to TranscriptionClientMessage(TranscriptionClientMessageType.STOP),
            "ConnectedEvent" to TranscriptionServerMessage(
                TranscriptionServerMessageType.CONNECTED,
                sessionId = DocsFixtures.SESSION_ID,
            ),
            "PartialEvent" to TranscriptionServerMessage(
                TranscriptionServerMessageType.PARTIAL,
                utteranceId = DocsFixtures.SEGMENT_ID,
                text = "오늘 회의에서는",
            ),
            "FinalEvent" to TranscriptionServerMessage(
                TranscriptionServerMessageType.FINAL,
                segmentId = DocsFixtures.SEGMENT_ID,
                utteranceId = DocsFixtures.NOTE_ID,
                sequence = 1,
                text = "오늘 회의에서는 출시 일정을 논의했습니다.",
                startedAtMs = 0,
                endedAtMs = 8_230,
            ),
            "CompletedEvent" to TranscriptionServerMessage(
                TranscriptionServerMessageType.COMPLETED,
                sessionId = DocsFixtures.SESSION_ID,
            ),
            "ErrorEvent" to TranscriptionServerMessage(
                TranscriptionServerMessageType.ERROR,
                code = TranscriptionErrorCode.OPENAI_TRANSCRIPTION_FAILED,
                message = "실시간 전사 처리에 실패했습니다.",
            ),
        )

        messages.forEach { (name, message) ->
            contract.assertJsonMessage(name, objectMapper.writeValueAsString(message))
        }
    }

    @Test
    fun `AsyncAPI의 모든 JSON example이 자기 schema와 일치한다`() {
        listOf(
            "CommitCommand",
            "StopCommand",
            "ConnectedEvent",
            "PartialEvent",
            "FinalEvent",
            "CompletedEvent",
            "ErrorEvent",
        ).forEach { name ->
            contract.assertJsonMessage(name, objectMapper.writeValueAsString(contract.messageExample(name)))
        }
    }

    @Test
    fun `PCM binary frame의 길이와 최대 크기를 검증한다`() {
        contract.assertBinaryFrame(byteArrayOf(0, 0), 1_048_576)
        assertThatThrownBy { contract.assertBinaryFrame(byteArrayOf(), 1_048_576) }
        assertThatThrownBy { contract.assertBinaryFrame(byteArrayOf(0), 1_048_576) }
        assertThatThrownBy { contract.assertBinaryFrame(ByteArray(1_048_578), 1_048_576) }
    }
}
