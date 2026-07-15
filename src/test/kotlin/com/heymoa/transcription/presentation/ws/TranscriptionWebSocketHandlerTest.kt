package com.heymoa.transcription.presentation.ws

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.common.presentation.api.security.UserAuthenticationToken
import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.openai.OpenAiTranscriptionDelay
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.springframework.util.unit.DataSize
import org.springframework.web.socket.BinaryMessage
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import java.net.URI
import java.time.Duration

class TranscriptionWebSocketHandlerTest :
    DescribeSpec({
        val sessionId = "0HZX2K7M9Q4AB"
        val userId = "0HZX2K7M9Q4AC"

        fun fixture(): Fixture {
            val streamHandler = mockk<TranscriptionStreamHandler>()
            val callback = slot<(TranscriptionStreamEvent) -> Unit>()
            val socket = mockk<WebSocketSession>(relaxed = true) {
                every { id } returns "socket"
                every { uri } returns URI("ws://localhost/ws/transcription-sessions/$sessionId")
                every { principal } returns UserAuthenticationToken.authenticated(userId)
                every { isOpen } returns true
            }
            every { streamHandler.connect(userId, sessionId, capture(callback)) } just Runs
            every { streamHandler.receiveAudio(sessionId, any()) } just Runs
            every { streamHandler.commit(sessionId) } just Runs
            every { streamHandler.stop(sessionId) } just Runs
            every { streamHandler.disconnect(sessionId) } just Runs
            every { streamHandler.clientProtocolError(sessionId) } just Runs
            val handler = TranscriptionWebSocketHandler(streamHandler, jacksonObjectMapper(), properties())
            handler.afterConnectionEstablished(socket)
            return Fixture(handler, streamHandler, socket, callback)
        }

        describe("WebSocket presentation 계약은") {
            it("인증 사용자와 경로 세션으로 stream을 연결한다") {
                val fixture = fixture()

                verify { fixture.streamHandler.connect(userId, sessionId, any()) }
            }

            it("binary audio를 stream Handler에 전달한다") {
                val fixture = fixture()

                fixture.handler.handleMessage(fixture.socket, BinaryMessage(byteArrayOf(1, 2)))

                verify { fixture.streamHandler.receiveAudio(sessionId, byteArrayOf(1, 2)) }
            }

            it("commit command를 stream Handler에 전달한다") {
                val fixture = fixture()

                fixture.handler.handleMessage(fixture.socket, TextMessage("""{"type":"commit"}"""))

                verify { fixture.streamHandler.commit(sessionId) }
            }

            it("stop command는 completed 이후 정상 종료한다") {
                val fixture = fixture()
                every { fixture.streamHandler.stop(sessionId) } answers {
                    fixture.callback.captured(TranscriptionStreamEvent.Completed(sessionId))
                }

                fixture.handler.handleMessage(fixture.socket, TextMessage("""{"type":"stop"}"""))

                verify { fixture.streamHandler.stop(sessionId) }
                verify { fixture.socket.close(CloseStatus.NORMAL) }
                verify(exactly = 0) { fixture.streamHandler.disconnect(sessionId) }
            }

            it("잘못된 JSON은 INVALID_CLIENT_MESSAGE를 보내고 1008로 닫는다") {
                val fixture = fixture()
                every { fixture.streamHandler.clientProtocolError(sessionId) } answers {
                    fixture.callback.captured(
                        TranscriptionStreamEvent.Error(
                            TranscriptionStreamEvent.Code.INVALID_CLIENT_MESSAGE,
                            "지원하지 않는 WebSocket message입니다.",
                        ),
                    )
                }

                fixture.handler.handleMessage(fixture.socket, TextMessage("{"))

                verify { fixture.streamHandler.clientProtocolError(sessionId) }
                verify { fixture.socket.close(CloseStatus.POLICY_VIOLATION) }
            }

            it("빈 frame과 홀수 byte frame은 INVALID_AUDIO_FRAME과 1008로 닫는다") {
                listOf(byteArrayOf(), byteArrayOf(1)).forEach { audio ->
                    val fixture = fixture()
                    every { fixture.streamHandler.receiveAudio(sessionId, audio) } answers {
                        fixture.callback.captured(
                            TranscriptionStreamEvent.Error(
                                TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME,
                                "PCM 오디오 frame은 비어 있지 않은 짝수 byte여야 합니다.",
                            ),
                        )
                    }

                    fixture.handler.handleMessage(fixture.socket, BinaryMessage(audio))

                    verify { fixture.socket.close(CloseStatus.POLICY_VIOLATION) }
                }
            }

            it("OpenAI 오류 event를 보낸 뒤 1011로 닫는다") {
                val fixture = fixture()

                fixture.callback.captured(
                    TranscriptionStreamEvent.Error(
                        TranscriptionStreamEvent.Code.OPENAI_TRANSCRIPTION_FAILED,
                        "실시간 전사 처리에 실패했습니다.",
                    ),
                )

                verify { fixture.socket.close(CloseStatus.SERVER_ERROR) }
            }

            it("비정상 transport close는 disconnect를 한 번만 호출한다") {
                val fixture = fixture()

                fixture.handler.afterConnectionClosed(fixture.socket, CloseStatus.SERVER_ERROR)
                fixture.handler.handleTransportError(fixture.socket, IllegalStateException("closed"))

                verify(exactly = 1) { fixture.streamHandler.disconnect(sessionId) }
            }
        }
    }) {
    private data class Fixture(
        val handler: TranscriptionWebSocketHandler,
        val streamHandler: TranscriptionStreamHandler,
        val socket: WebSocketSession,
        val callback: io.mockk.CapturingSlot<(TranscriptionStreamEvent) -> Unit>,
    )

    companion object {
        private fun properties() = TranscriptionProperties(
            Duration.ofMinutes(1),
            TranscriptionProperties.WebSocketProperties(
                DataSize.ofMegabytes(1),
                DataSize.ofKilobytes(16),
                Duration.ofSeconds(60),
                Duration.ofSeconds(10),
                DataSize.ofMegabytes(4),
            ),
            TranscriptionProperties.OpenAiProperties(
                "test-key",
                URI("wss://api.openai.com/v1/realtime"),
                OpenAiTranscriptionDelay.LOW,
                Duration.ofSeconds(5),
                Duration.ofSeconds(10),
                Duration.ofSeconds(15),
            ),
        )
    }
}
