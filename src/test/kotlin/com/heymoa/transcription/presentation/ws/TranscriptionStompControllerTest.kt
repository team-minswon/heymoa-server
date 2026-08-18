package com.heymoa.transcription.presentation.ws

import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.presentation.ws.dto.TranscriptionServerMessage
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import org.springframework.messaging.simp.SimpMessageHeaderAccessor
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.web.socket.messaging.SessionDisconnectEvent
import java.security.Principal

class TranscriptionStompControllerTest :
    DescribeSpec({
        val transcriptionSessionId = "0HZX2K7M9Q4AB"
        val otherSessionId = "0HZX2K7M9Q4AD"
        val userId = "0HZX2K7M9Q4AC"
        val stompSessionId = "stomp-session"
        val replyId = "550e8400-e29b-41d4-a716-446655440000"

        fun fixture(): Fixture {
            val streamHandler = mockk<TranscriptionStreamHandler>()
            val messagingTemplate = mockk<SimpMessagingTemplate>(relaxed = true)
            val callback = slot<(TranscriptionStreamEvent) -> Unit>()
            every { streamHandler.connect(userId, transcriptionSessionId, capture(callback)) } just Runs
            every { streamHandler.receiveAudio(transcriptionSessionId, any(), any(), any()) } just Runs
            every { streamHandler.stop(transcriptionSessionId, any()) } just Runs
            every { streamHandler.invalidAudioFrame(transcriptionSessionId, any()) } just Runs
            every { streamHandler.disconnect(transcriptionSessionId) } just Runs
            every { streamHandler.clientProtocolError(transcriptionSessionId) } just Runs
            val controller = TranscriptionStompController(streamHandler, messagingTemplate)
            controller.connect(transcriptionSessionId, stompSessionId, replyId, Principal { userId })
            return Fixture(controller, streamHandler, messagingTemplate, callback)
        }

        describe("STOMP 전사 연결은") {
            it("인증 사용자와 전사 세션을 연결하고 해당 STOMP 세션 queue로 event를 보낸다") {
                val fixture = fixture()
                fixture.callback.captured(TranscriptionStreamEvent.Connected(transcriptionSessionId))

                verify { fixture.streamHandler.connect(userId, transcriptionSessionId, any()) }
                verify {
                    fixture.messagingTemplate.convertAndSendToUser(
                        stompSessionId,
                        "/queue/transcription-sessions/$replyId/events",
                        TranscriptionServerMessage.from(TranscriptionStreamEvent.Connected(transcriptionSessionId)),
                        match<Map<String, Any>> {
                            it[SimpMessageHeaderAccessor.SESSION_ID_HEADER] == stompSessionId
                        },
                    )
                }
            }

            it("audio와 stop을 수신 순서대로 stream Handler에 전달한다") {
                val fixture = fixture()
                val audio = byteArrayOf(1, 2)

                fixture.controller.audio(transcriptionSessionId, stompSessionId, "7", "16000", audio)
                fixture.controller.stop(
                    transcriptionSessionId,
                    stompSessionId,
                    TranscriptionStompController.StopCommand("stop", 7),
                )

                verifyOrder {
                    fixture.streamHandler.receiveAudio(transcriptionSessionId, 7, 16_000, audio)
                    fixture.streamHandler.stop(transcriptionSessionId, 7)
                }
            }

            it("좌표 header가 없는 조각을 INVALID_AUDIO_FRAME으로 끊는다") {
                val fixture = fixture()

                fixture.controller.audio(transcriptionSessionId, stompSessionId, null, "16000", byteArrayOf(1, 2))

                verify(exactly = 0) {
                    fixture.streamHandler.receiveAudio(transcriptionSessionId, any(), any(), any())
                }
                verify { fixture.streamHandler.invalidAudioFrame(transcriptionSessionId, any()) }
            }

            it("stop body가 없으면 보낸 조각이 없는 것으로 본다") {
                val fixture = fixture()

                fixture.controller.stop(transcriptionSessionId, stompSessionId, null)

                verify {
                    fixture.streamHandler.stop(
                        transcriptionSessionId,
                        TranscriptionStompController.NO_CHUNK_SENT,
                    )
                }
            }

            it("바인딩되지 않은 다른 전사 세션 destination을 거부한다") {
                val fixture = fixture()

                fixture.controller.audio(otherSessionId, stompSessionId, "0", "0", byteArrayOf(1, 2))

                verify { fixture.streamHandler.clientProtocolError(transcriptionSessionId) }
                verify(exactly = 0) {
                    fixture.streamHandler.receiveAudio(otherSessionId, any(), any(), any())
                }
            }

            it("이미 바인딩된 STOMP session의 두 번째 connect를 거절하고 기존 세션을 끊는다") {
                // destination 불일치와 달리 여기서 끊기는 것은 **이미 정상 동작 중인** 세션이다.
                // 새로 요청한 세션이 아니라 바인딩되어 있던 세션에 clientProtocolError가 가야 한다.
                val fixture = fixture()

                fixture.controller.connect(otherSessionId, stompSessionId, replyId, Principal { userId })

                verify(exactly = 1) { fixture.streamHandler.clientProtocolError(transcriptionSessionId) }
                verify(exactly = 1) { fixture.streamHandler.connect(userId, transcriptionSessionId, any()) }
                verify(exactly = 0) { fixture.streamHandler.connect(any(), otherSessionId, any()) }
            }

            it("terminal event 이후 STOMP disconnect는 완료 세션을 중단하지 않는다") {
                val fixture = fixture()
                fixture.callback.captured(TranscriptionStreamEvent.Completed(transcriptionSessionId))
                val event = mockk<SessionDisconnectEvent> {
                    every { sessionId } returns stompSessionId
                }

                fixture.controller.disconnect(event)

                verify(exactly = 0) { fixture.streamHandler.disconnect(transcriptionSessionId) }
            }

            it("terminal event 이후 도착한 지연 command는 예외 없이 무시한다") {
                val fixture = fixture()
                fixture.callback.captured(TranscriptionStreamEvent.Completed(transcriptionSessionId))

                fixture.controller.audio(transcriptionSessionId, stompSessionId, "0", "0", byteArrayOf(1, 2))
                fixture.controller.stop(transcriptionSessionId, stompSessionId, null)

                verify(exactly = 0) {
                    fixture.streamHandler.receiveAudio(transcriptionSessionId, any(), any(), any())
                }
                verify(exactly = 0) { fixture.streamHandler.stop(transcriptionSessionId, any()) }
            }

            it("활성 STOMP 연결 종료는 stream disconnect를 한 번 호출한다") {
                val fixture = fixture()
                val event = mockk<SessionDisconnectEvent> {
                    every { sessionId } returns stompSessionId
                }

                fixture.controller.disconnect(event)
                fixture.controller.disconnect(event)

                verify(exactly = 1) { fixture.streamHandler.disconnect(transcriptionSessionId) }
            }
        }
    }) {
    private data class Fixture(
        val controller: TranscriptionStompController,
        val streamHandler: TranscriptionStreamHandler,
        val messagingTemplate: SimpMessagingTemplate,
        val callback: io.mockk.CapturingSlot<(TranscriptionStreamEvent) -> Unit>,
    )
}
