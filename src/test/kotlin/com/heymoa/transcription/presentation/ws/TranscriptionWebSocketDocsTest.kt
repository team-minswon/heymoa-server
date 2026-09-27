package com.heymoa.transcription.presentation.ws

import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.asyncapi.AsyncApiContract
import com.heymoa.transcription.presentation.ws.dto.TranscriptionErrorCode
import com.heymoa.transcription.presentation.ws.dto.TranscriptionServerMessage
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper

class TranscriptionWebSocketDocsTest {
    private val objectMapper = jacksonObjectMapper()
    private val contract = AsyncApiContract.load()

    @Test
    fun `실제 WebSocket DTO 직렬화가 AsyncAPI message schema와 일치한다`() {
        val messages = listOf(
            "ConnectedEvent" to TranscriptionServerMessage.Connected(DocsFixtures.SESSION_ID, 2, 299),
            "ReattachEvent" to TranscriptionServerMessage.Reattach(delayMs = 1_840, reason = "SERVER_DRAINING"),
            "ReattachEvent" to
                TranscriptionServerMessage.Reattach(delayMs = 0, reason = "SERVER_DRAINING", overlap = true),
            "SupersededEvent" to TranscriptionServerMessage.Superseded(DocsFixtures.SESSION_ID),
            "PartialEvent" to TranscriptionServerMessage.Partial(
                utteranceId = DocsFixtures.SEGMENT_ID,
                confirmedText = "오늘 회의에서는",
                // **빈 토막도 키는 나가야 한다** — web 이 strictObject 로 받아서 없으면 거절한다.
                pendingText = " 온보딩",
            ),
            "FinalEvent" to TranscriptionServerMessage.Final(
                segmentId = DocsFixtures.SEGMENT_ID,
                utteranceId = DocsFixtures.NOTE_ID,
                sequence = 1,
                text = "오늘 회의에서는 출시 일정을 논의했습니다.",
                startedAtMs = 0,
                endedAtMs = 8_230,
                // 실시간에는 항상 비어 있다. **키가 사라지면 안 된다** — web 이 strictObject 로 받는다
                speakerLabel = null,
            ),
            "AckEvent" to TranscriptionServerMessage.Ack(throughChunkSeq = 300),
            "CaptureStateEvent" to TranscriptionServerMessage.CaptureState(state = "DEGRADED"),
            "CompletedEvent" to TranscriptionServerMessage.Completed(DocsFixtures.SESSION_ID),
            // 까닭이 없는 오류는 키가 없다. 계약이 닫혀 있어 null 로 나가면 여기서 걸린다
            "ErrorEvent" to TranscriptionServerMessage.Error(
                code = TranscriptionErrorCode.STT_TRANSCRIPTION_FAILED,
                message = "실시간 전사 처리에 실패했습니다.",
            ),
            "ErrorEvent" to TranscriptionServerMessage.Error(
                code = TranscriptionErrorCode.SESSION_NOT_CONNECTABLE,
                message = "회의가 끝나 이 녹음을 더 받을 수 없습니다.",
                reason = "MEETING_ENDED",
            ),
        )

        messages.forEach { (name, message) ->
            contract.assertJsonMessage(name, objectMapper.writeValueAsString(message))
        }
    }

    @Test
    fun `AsyncAPI의 모든 JSON example이 자기 schema와 일치한다`() {
        listOf(
            "ConnectedEvent",
            "ReattachEvent",
            "SupersededEvent",
            "PartialEvent",
            "FinalEvent",
            "AckEvent",
            "CaptureStateEvent",
            "CompletedEvent",
            "ErrorEvent",
        ).forEach { name ->
            contract.assertJsonMessage(name, objectMapper.writeValueAsString(contract.messageExample(name)))
        }
    }

    @Test
    fun `브라우저가 보내는 stop command도 계약과 일치한다`() {
        // 서버 → 브라우저만 보면 반쪽이다. finalChunkSeq 가 봉인을 가르므로 이쪽도 못박는다.
        contract.assertJsonMessage(
            "StopCommand",
            objectMapper.writeValueAsString(TranscriptionStompController.StopCommand("stop", 421)),
        )
    }

    @Test
    fun `STOMP destination이 실제 controller mapping과 일치한다`() {
        contract.assertChannelAddress("connectCommand", "/app/transcription-sessions/{sessionId}/connect")
        contract.assertChannelAddress("audioCommand", "/app/transcription-sessions/{sessionId}/audio")
        contract.assertChannelAddress("stopCommand", "/app/transcription-sessions/{sessionId}/stop")
        contract.assertChannelAddress(
            "transcriptionEvents",
            "/user/queue/transcription-sessions/{replyId}/events",
        )
    }

    @Test
    fun `PCM binary frame의 길이와 최대 크기를 계약에서 읽어 검증한다`() {
        // 상한을 리터럴로 넘기지 않는다. 계약의 maxLength가 원본이고, 여기 숫자를 또 적으면 갈린다.
        val maxLength = contract.binaryMaxLength("PcmAudio")

        contract.assertBinaryFrame("PcmAudio", byteArrayOf(0, 0))
        assertThatThrownBy { contract.assertBinaryFrame("PcmAudio", byteArrayOf()) }
        assertThatThrownBy { contract.assertBinaryFrame("PcmAudio", byteArrayOf(0)) }
        assertThatThrownBy { contract.assertBinaryFrame("PcmAudio", ByteArray(maxLength + 2)) }
    }
}
