package com.heymoa.transcription.presentation.ws

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.common.presentation.api.security.UserAuthenticationToken
import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.infra.TranscriptionProperties
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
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
        val properties = TranscriptionProperties(
            Duration.ofMinutes(1),
            TranscriptionProperties.WebSocketProperties(
                DataSize.ofMegabytes(1),
                DataSize.ofKilobytes(16),
                Duration.ofSeconds(60),
                Duration.ofSeconds(10),
                DataSize.ofMegabytes(4),
            ),
        )

        fun socket(): WebSocketSession = mockk(relaxed = true) {
            every { id } returns "socket"
            every { uri } returns URI("ws://localhost/ws/transcription-sessions/$sessionId")
            every { principal } returns UserAuthenticationToken.authenticated(userId)
            every { isOpen } returns true
        }

        describe("WebSocket 연결은") {
            it("인증 사용자와 경로 세션으로 stream을 연결한다") {
                val streamHandler = mockk<TranscriptionStreamHandler>()
                val handler = TranscriptionWebSocketHandler(streamHandler, jacksonObjectMapper(), properties)
                val socket = socket()
                every { streamHandler.connect(userId, sessionId, any()) } just Runs

                handler.afterConnectionEstablished(socket)

                verify { streamHandler.connect(userId, sessionId, any()) }
            }

            it("binary audio와 stop message를 위임한다") {
                val streamHandler = mockk<TranscriptionStreamHandler>()
                val handler = TranscriptionWebSocketHandler(streamHandler, jacksonObjectMapper(), properties)
                val socket = socket()
                every { streamHandler.connect(userId, sessionId, any()) } just Runs
                every { streamHandler.receiveAudio(sessionId, any()) } just Runs
                every { streamHandler.stop(sessionId) } just Runs
                handler.afterConnectionEstablished(socket)

                handler.handleMessage(socket, BinaryMessage(byteArrayOf(1, 2)))
                handler.handleMessage(socket, TextMessage("""{"type":"stop"}"""))

                verify { streamHandler.receiveAudio(sessionId, byteArrayOf(1, 2)) }
                verify { streamHandler.stop(sessionId) }
            }

            it("비정상 종료는 disconnect를 한 번 호출한다") {
                val streamHandler = mockk<TranscriptionStreamHandler>()
                val handler = TranscriptionWebSocketHandler(streamHandler, jacksonObjectMapper(), properties)
                val socket = socket()
                every { streamHandler.connect(userId, sessionId, any()) } just Runs
                every { streamHandler.disconnect(sessionId) } just Runs
                handler.afterConnectionEstablished(socket)

                handler.afterConnectionClosed(socket, CloseStatus.SERVER_ERROR)
                handler.handleTransportError(socket, IllegalStateException("closed"))

                verify(exactly = 1) { streamHandler.disconnect(sessionId) }
            }
        }
    })
