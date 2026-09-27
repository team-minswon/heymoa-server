package com.heymoa.transcription.presentation.ws

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.transcription.application.TranscriptionAttachmentSink
import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.application.dto.ReconnectReason
import com.heymoa.transcription.application.dto.ReconnectReport
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.application.exception.SessionHeldByAnotherDeviceException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.presentation.ws.dto.TranscriptionErrorCode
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
import java.time.Instant

class TranscriptionStompControllerTest :
    DescribeSpec({
        val transcriptionSessionId = "0HZX2K7M9Q4AB"
        val otherSessionId = "0HZX2K7M9Q4AD"
        val userId = "0HZX2K7M9Q4AC"
        val stompSessionId = "stomp-session"
        val replyId = "550e8400-e29b-41d4-a716-446655440000"

        fun fixture(clientInstanceId: String? = null, resendFromSeq: String? = null): Fixture {
            val streamHandler = mockk<TranscriptionStreamHandler>()
            val messagingTemplate = mockk<SimpMessagingTemplate>(relaxed = true)
            val socketRegistry = mockk<TranscriptionSocketRegistry>(relaxed = true) {
                every { openedAt(any()) } returns null
            }
            val sink = slot<TranscriptionAttachmentSink>()
            every {
                streamHandler.attach(userId, transcriptionSessionId, any(), any(), stompSessionId, capture(sink), any())
            } just Runs
            every { streamHandler.receiveAudio(transcriptionSessionId, stompSessionId, any(), any(), any()) } just Runs
            every { streamHandler.stop(transcriptionSessionId, stompSessionId, any()) } just Runs
            every { streamHandler.invalidAudioFrame(transcriptionSessionId, stompSessionId, any()) } just Runs
            every { streamHandler.detach(transcriptionSessionId, stompSessionId) } just Runs
            every { streamHandler.clientProtocolError(transcriptionSessionId, stompSessionId) } just Runs
            val controller = TranscriptionStompController(streamHandler, messagingTemplate, socketRegistry)
            controller.connect(
                transcriptionSessionId,
                stompSessionId,
                replyId,
                clientInstanceId,
                resendFromSeq,
                Principal { userId },
            )
            return Fixture(controller, streamHandler, messagingTemplate, socketRegistry, sink)
        }

        fun disconnectEvent() = mockk<SessionDisconnectEvent> { every { sessionId } returns stompSessionId }

        describe("STOMP 전사 연결은") {
            it("인증 사용자를 전사 세션에 부착하고 해당 STOMP 세션 queue로 event를 보낸다") {
                val fixture = fixture("tab-1", resendFromSeq = "30")
                val connected = TranscriptionStreamEvent.Connected(transcriptionSessionId, 1, -1)
                fixture.sink.captured.emit(connected)

                verify {
                    fixture.streamHandler.attach(
                        userId,
                        transcriptionSessionId,
                        "tab-1",
                        30,
                        stompSessionId,
                        any(),
                        ReconnectReport.INITIAL,
                    )
                }
                verify {
                    fixture.messagingTemplate.convertAndSendToUser(
                        stompSessionId,
                        "/queue/transcription-sessions/$replyId/events",
                        TranscriptionServerMessage.from(connected),
                        match<Map<String, Any>> {
                            it[SimpMessageHeaderAccessor.SESSION_ID_HEADER] == stompSessionId
                        },
                    )
                }
            }

            it("다른 기기가 녹음 중이면 SESSION_NOT_CONNECTABLE 로 알린다") {
                val streamHandler = mockk<TranscriptionStreamHandler>()
                val messagingTemplate = mockk<SimpMessagingTemplate>(relaxed = true)
                every { streamHandler.attach(any(), any(), any(), any(), any(), any(), any()) } throws
                    SessionHeldByAnotherDeviceException()
                val controller =
                    TranscriptionStompController(streamHandler, messagingTemplate, mockk(relaxed = true))

                controller.connect(transcriptionSessionId, stompSessionId, replyId, "tab-2", null, Principal { userId })

                verify {
                    messagingTemplate.convertAndSendToUser(
                        stompSessionId,
                        any(),
                        match<TranscriptionServerMessage> {
                            it is TranscriptionServerMessage.Error &&
                                it.code == TranscriptionErrorCode.SESSION_NOT_CONNECTABLE
                        },
                        any<Map<String, Any>>(),
                    )
                }
            }

            // D-17. 끊김 분포를 운영에서 다시 볼 수 있는 유일한 길이다
            it("web 이 알린 재부착 사정과 이 서버에서 소켓이 열린 시각을 부착에 넘긴다") {
                val streamHandler = mockk<TranscriptionStreamHandler>(relaxed = true)
                val opened = Instant.parse("2026-09-27T08:00:00Z")
                val registry = mockk<TranscriptionSocketRegistry> { every { openedAt(stompSessionId) } returns opened }
                val controller = TranscriptionStompController(streamHandler, mockk(relaxed = true), registry)

                controller.connect(
                    transcriptionSessionId,
                    stompSessionId,
                    replyId,
                    "tab-1",
                    null,
                    Principal { userId },
                    "no_receive",
                    "20500",
                    "210",
                )

                verify {
                    streamHandler.attach(
                        userId,
                        transcriptionSessionId,
                        "tab-1",
                        null,
                        stompSessionId,
                        any(),
                        ReconnectReport(ReconnectReason.NO_RECEIVE, 20_500, 210, opened),
                    )
                }
            }

            // 신뢰 경계다. 브라우저가 무엇을 보내든 부착은 막지 않고 로그에 못 믿을 값을 싣지 않는다
            it("모르는 이유와 범위 밖 수는 버리고 부착은 그대로 한다") {
                val streamHandler = mockk<TranscriptionStreamHandler>(relaxed = true)
                val registry = mockk<TranscriptionSocketRegistry> { every { openedAt(any()) } returns null }
                val controller = TranscriptionStompController(streamHandler, mockk(relaxed = true), registry)

                controller.connect(
                    transcriptionSessionId,
                    stompSessionId,
                    replyId,
                    null,
                    null,
                    Principal { userId },
                    "x\nreason=initial",
                    "-5",
                    "9999999999",
                )

                verify {
                    streamHandler.attach(
                        userId,
                        transcriptionSessionId,
                        null,
                        null,
                        stompSessionId,
                        any(),
                        ReconnectReport(ReconnectReason.UNKNOWN, null, null),
                    )
                }
            }

            // D-10. 녹음자가 끊긴 사이 남이 회의를 끝냈다. web 이 「회의가 끝나 … 올리지 못했어요」를 말한다
            it("회의가 끝나 붙지 못하면 SESSION_NOT_CONNECTABLE 에 MEETING_ENDED 까닭을 싣는다") {
                listOf(
                    MeetingAlreadyEndedException() to "MEETING_ENDED",
                    TranscriptionSessionNotActiveException() to "SESSION_CLOSED",
                ).forEach { (exception, reason) ->
                    val streamHandler = mockk<TranscriptionStreamHandler>()
                    val messagingTemplate = mockk<SimpMessagingTemplate>(relaxed = true)
                    every { streamHandler.attach(any(), any(), any(), any(), any(), any(), any()) } throws exception
                    val controller =
                        TranscriptionStompController(streamHandler, messagingTemplate, mockk(relaxed = true))

                    controller.connect(
                        transcriptionSessionId,
                        stompSessionId,
                        replyId,
                        null,
                        null,
                        Principal {
                            userId
                        },
                    )

                    verify {
                        messagingTemplate.convertAndSendToUser(
                            stompSessionId,
                            any(),
                            match<TranscriptionServerMessage> {
                                it is TranscriptionServerMessage.Error &&
                                    it.code == TranscriptionErrorCode.SESSION_NOT_CONNECTABLE &&
                                    it.reason == reason
                            },
                            any<Map<String, Any>>(),
                        )
                    }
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
                    fixture.streamHandler.receiveAudio(transcriptionSessionId, stompSessionId, 7, 16_000, audio)
                    fixture.streamHandler.stop(transcriptionSessionId, stompSessionId, 7)
                }
            }

            it("좌표 header가 없는 조각을 INVALID_AUDIO_FRAME으로 끊는다") {
                val fixture = fixture()

                fixture.controller.audio(transcriptionSessionId, stompSessionId, null, "16000", byteArrayOf(1, 2))

                verify(exactly = 0) {
                    fixture.streamHandler.receiveAudio(transcriptionSessionId, any(), any(), any(), any())
                }
                verify { fixture.streamHandler.invalidAudioFrame(transcriptionSessionId, stompSessionId, any()) }
            }

            it("stop body가 없으면 보낸 조각이 없는 것으로 본다") {
                val fixture = fixture()

                fixture.controller.stop(transcriptionSessionId, stompSessionId, null)

                verify {
                    fixture.streamHandler.stop(
                        transcriptionSessionId,
                        stompSessionId,
                        TranscriptionStompController.NO_CHUNK_SENT,
                    )
                }
            }

            it("바인딩되지 않은 다른 전사 세션 destination을 거부한다") {
                val fixture = fixture()

                fixture.controller.audio(otherSessionId, stompSessionId, "0", "0", byteArrayOf(1, 2))

                verify { fixture.streamHandler.clientProtocolError(transcriptionSessionId, stompSessionId) }
                verify(exactly = 0) {
                    fixture.streamHandler.receiveAudio(otherSessionId, any(), any(), any(), any())
                }
            }

            it("이미 바인딩된 STOMP session의 두 번째 connect를 거절하고 기존 세션을 끊는다") {
                val fixture = fixture()

                fixture.controller.connect(otherSessionId, stompSessionId, replyId, null, null, Principal { userId })

                verify(exactly = 1) {
                    fixture.streamHandler.clientProtocolError(transcriptionSessionId, stompSessionId)
                }
                verify(exactly = 0) {
                    fixture.streamHandler.attach(any(), otherSessionId, any(), any(), any(), any(), any())
                }
            }

            it("STOMP 연결이 끊기면 세션을 끝내지 않고 부착만 뗀다 - 한 번") {
                val fixture = fixture()

                fixture.controller.disconnect(disconnectEvent())
                fixture.controller.disconnect(disconnectEvent())

                verify(exactly = 1) { fixture.streamHandler.detach(transcriptionSessionId, stompSessionId) }
            }

            it("서버가 닫은 소켓은 WebSocket 을 닫고, 뒤따르는 disconnect 가 부착을 다시 떼지 않는다") {
                val fixture = fixture()

                fixture.sink.captured.close()
                fixture.controller.disconnect(disconnectEvent())

                verify { fixture.socketRegistry.close(stompSessionId) }
                verify(exactly = 0) { fixture.streamHandler.detach(any(), any()) }
            }
        }
    }) {
    private data class Fixture(
        val controller: TranscriptionStompController,
        val streamHandler: TranscriptionStreamHandler,
        val messagingTemplate: SimpMessagingTemplate,
        val socketRegistry: TranscriptionSocketRegistry,
        val sink: io.mockk.CapturingSlot<TranscriptionAttachmentSink>,
    )
}
