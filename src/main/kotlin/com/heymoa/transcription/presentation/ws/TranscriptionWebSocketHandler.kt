package com.heymoa.transcription.presentation.ws

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.presentation.ws.dto.TranscriptionClientMessage
import com.heymoa.transcription.presentation.ws.dto.TranscriptionClientMessageType
import com.heymoa.transcription.presentation.ws.dto.TranscriptionServerMessage
import org.slf4j.LoggerFactory
import org.springframework.security.core.Authentication
import org.springframework.stereotype.Component
import org.springframework.web.socket.BinaryMessage
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.handler.AbstractWebSocketHandler
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

@Component
class TranscriptionWebSocketHandler(
    private val streamHandler: TranscriptionStreamHandler,
    private val objectMapper: ObjectMapper,
    private val properties: TranscriptionProperties,
) : AbstractWebSocketHandler() {
    private val connections = ConcurrentHashMap<String, Connection>()

    override fun afterConnectionEstablished(session: WebSocketSession) {
        val sessionId = extractSessionId(session)
        val userId = extractUserId(session)
        logger.info(
            "전사 WebSocket 연결 수립: sessionId={}, socketId={}, userId={}, remoteAddress={}",
            sessionId,
            session.id,
            userId,
            session.remoteAddress,
        )
        val limits = properties.websocket
        val outbound = ConcurrentWebSocketSessionDecorator(
            session,
            limits.sendTimeLimit.toMillis().toInt(),
            limits.sendBufferSize.toBytes().toInt(),
        )
        val connection = Connection(sessionId, outbound)
        connections[session.id] = connection
        try {
            streamHandler.connect(userId, sessionId) { event ->
                val message = TranscriptionServerMessage.from(event)
                val payload = objectMapper.writeValueAsString(message)
                outbound.sendMessage(TextMessage(payload))
                when (event) {
                    is TranscriptionStreamEvent.Completed -> {
                        logger.info("전사 WebSocket completed 전송: sessionId={}, socketId={}", sessionId, session.id)
                        closeOnce(connection, CloseStatus.NORMAL)
                    }

                    is TranscriptionStreamEvent.Error -> {
                        logger.warn(
                            "전사 WebSocket error 전송: sessionId={}, socketId={}, code={}, message={}",
                            sessionId,
                            session.id,
                            event.code,
                            event.message,
                        )
                        val status = when (event.code) {
                            TranscriptionStreamEvent.Code.INVALID_CLIENT_MESSAGE,
                            TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME,
                            -> CloseStatus.POLICY_VIOLATION

                            else -> CloseStatus.SERVER_ERROR
                        }
                        closeOnce(connection, status)
                    }

                    else -> Unit
                }
            }
        } catch (e: Exception) {
            connections.remove(session.id)
            logger.warn("전사 WebSocket 초기화 실패: sessionId={}, socketId={}", sessionId, session.id, e)
            throw e
        }
    }

    override fun handleBinaryMessage(session: WebSocketSession, message: BinaryMessage) {
        val connection = requireConnection(session)
        val bytes = ByteArray(message.payload.remaining())
        message.payload.get(bytes)
        streamHandler.receiveAudio(connection.sessionId, bytes)
    }

    override fun handleTextMessage(session: WebSocketSession, message: TextMessage) {
        val connection = requireConnection(session)
        val clientMessage = try {
            objectMapper.readValue<TranscriptionClientMessage>(message.payload)
        } catch (_: Exception) {
            streamHandler.clientProtocolError(connection.sessionId)
            return
        }
        when (clientMessage.type) {
            TranscriptionClientMessageType.COMMIT -> streamHandler.commit(connection.sessionId)
            TranscriptionClientMessageType.STOP -> streamHandler.stop(connection.sessionId)
        }
    }

    override fun handleTransportError(session: WebSocketSession, exception: Throwable) {
        logger.warn("전사 WebSocket transport 오류: socketId={}", session.id, exception)
        disconnectOnce(session)
        if (session.isOpen) session.close(CloseStatus.SERVER_ERROR)
    }

    override fun afterConnectionClosed(session: WebSocketSession, status: CloseStatus) {
        logger.info(
            "전사 WebSocket 종료: socketId={}, code={}, reason={}",
            session.id,
            status.code,
            status.reason,
        )
        disconnectOnce(session)
    }

    private fun closeOnce(connection: Connection, status: CloseStatus) {
        if (connection.terminal.compareAndSet(false, true)) {
            connection.outbound.close(status)
        }
    }

    private fun disconnectOnce(session: WebSocketSession) {
        val connection = connections.remove(session.id) ?: return
        if (connection.terminal.compareAndSet(false, true)) {
            streamHandler.disconnect(connection.sessionId)
        }
    }

    private fun requireConnection(session: WebSocketSession): Connection =
        checkNotNull(connections[session.id]) { "활성 WebSocket 연결이 아닙니다." }

    private fun extractUserId(session: WebSocketSession): String {
        val authentication = session.principal as? Authentication
            ?: throw IllegalArgumentException("인증된 사용자만 연결할 수 있습니다.")
        val principal = authentication.principal as? UserPrincipal
            ?: throw IllegalArgumentException("사용자 인증 정보가 올바르지 않습니다.")
        return principal.userId
    }

    private fun extractSessionId(session: WebSocketSession): String {
        val sessionId = session.uri?.path?.substringAfterLast('/')
            ?: throw IllegalArgumentException("전사 세션 ID가 없습니다.")
        require(sessionId.length == 13) { "전사 세션 ID는 13자리여야 합니다." }
        return sessionId
    }

    private data class Connection(
        val sessionId: String,
        val outbound: WebSocketSession,
        val terminal: AtomicBoolean = AtomicBoolean(false),
    )

    companion object {
        private val logger = LoggerFactory.getLogger(TranscriptionWebSocketHandler::class.java)
    }
}
