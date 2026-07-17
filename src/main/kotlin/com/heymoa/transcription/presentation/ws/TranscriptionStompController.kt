package com.heymoa.transcription.presentation.ws

import com.heymoa.common.domain.BaseException
import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.presentation.ws.dto.TranscriptionServerMessage
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.messaging.handler.annotation.DestinationVariable
import org.springframework.messaging.handler.annotation.Header
import org.springframework.messaging.handler.annotation.MessageMapping
import org.springframework.messaging.handler.annotation.Payload
import org.springframework.messaging.simp.SimpMessageHeaderAccessor
import org.springframework.messaging.simp.SimpMessageType
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.stereotype.Controller
import org.springframework.web.socket.messaging.SessionDisconnectEvent
import java.security.Principal
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Controller
class TranscriptionStompController(
    private val streamHandler: TranscriptionStreamHandler,
    private val messagingTemplate: SimpMessagingTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val connections = ConcurrentHashMap<String, Connection>()

    @MessageMapping("/transcription-sessions/{sessionId}/connect")
    fun connect(
        @DestinationVariable sessionId: String,
        @Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) stompSessionId: String,
        @Header("reply-id") replyId: String,
        principal: Principal,
    ) {
        val normalizedReplyId = UUID.fromString(replyId).toString()
        val connection = Connection(sessionId, stompSessionId, normalizedReplyId)
        val existing = connections.putIfAbsent(stompSessionId, connection)
        if (existing != null) {
            log.warn(
                "전사 STOMP 중복 connect 거절: userId={}, stompSessionId={}, boundSessionId={}, requestedSessionId={}",
                principal.name,
                stompSessionId,
                existing.transcriptionSessionId,
                sessionId,
            )
            streamHandler.clientProtocolError(existing.transcriptionSessionId)
            return
        }

        log.debug(
            "전사 STOMP session 바인딩: sessionId={}, stompSessionId={}, userId={}",
            sessionId,
            stompSessionId,
            principal.name,
        )
        try {
            streamHandler.connect(principal.name, sessionId) { event ->
                send(connection, event)
                val isTerminal = event is TranscriptionStreamEvent.Completed || event is TranscriptionStreamEvent.Error
                if (isTerminal) {
                    connections.remove(stompSessionId, connection)
                }
            }
        } catch (exception: Exception) {
            connections.remove(stompSessionId, connection)
            if (exception is BaseException) {
                log.warn(
                    "전사 STOMP 초기화 거절: userId={}, sessionId={}, stompSessionId={}, exception={}",
                    principal.name,
                    sessionId,
                    stompSessionId,
                    exception.javaClass.simpleName,
                )
            } else {
                log.error(
                    "전사 STOMP 초기화 실패: userId={}, sessionId={}, stompSessionId={}",
                    principal.name,
                    sessionId,
                    stompSessionId,
                    exception,
                )
            }
            val error = TranscriptionStreamEvent.Error(
                TranscriptionStreamEvent.Code.STT_CONNECTION_FAILED,
                "실시간 전사 서버에 연결하지 못했습니다.",
            )
            send(connection, error)
        }
    }

    @MessageMapping("/transcription-sessions/{sessionId}/audio")
    fun audio(
        @DestinationVariable sessionId: String,
        @Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) stompSessionId: String,
        @Payload(required = false) audio: ByteArray?,
    ) {
        val payload = audio ?: byteArrayOf()
        withBoundConnection(stompSessionId, sessionId) {
            streamHandler.receiveAudio(sessionId, payload)
        }
    }

    @MessageMapping("/transcription-sessions/{sessionId}/commit")
    fun commit(
        @DestinationVariable sessionId: String,
        @Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) stompSessionId: String,
    ) {
        withBoundConnection(stompSessionId, sessionId) {
            streamHandler.commit(sessionId)
        }
    }

    @MessageMapping("/transcription-sessions/{sessionId}/stop")
    fun stop(
        @DestinationVariable sessionId: String,
        @Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) stompSessionId: String,
    ) {
        withBoundConnection(stompSessionId, sessionId) {
            streamHandler.stop(sessionId)
        }
    }

    @EventListener
    fun disconnect(event: SessionDisconnectEvent) {
        val stompSessionId = event.sessionId
        val connection = connections.remove(stompSessionId) ?: return
        log.debug(
            "전사 STOMP session 해제: sessionId={}, stompSessionId={}",
            connection.transcriptionSessionId,
            stompSessionId,
        )
        streamHandler.disconnect(connection.transcriptionSessionId)
    }

    private fun withBoundConnection(stompSessionId: String, transcriptionSessionId: String, action: () -> Unit) {
        val connection = connections[stompSessionId] ?: return
        if (connection.transcriptionSessionId != transcriptionSessionId) {
            log.warn(
                "전사 STOMP session 불일치: stompSessionId={}, boundSessionId={}, requestedSessionId={}",
                stompSessionId,
                connection.transcriptionSessionId,
                transcriptionSessionId,
            )
            streamHandler.clientProtocolError(connection.transcriptionSessionId)
            return
        }
        action()
    }

    private fun send(connection: Connection, event: TranscriptionStreamEvent) {
        val headerAccessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE)
        headerAccessor.sessionId = connection.stompSessionId
        headerAccessor.setLeaveMutable(true)

        val headers = headerAccessor.messageHeaders
        val destination = "/queue/transcription-sessions/${connection.replyId}/events"
        val message = TranscriptionServerMessage.from(event)

        messagingTemplate.convertAndSendToUser(
            connection.stompSessionId,
            destination,
            message,
            headers,
        )
    }

    private data class Connection(val transcriptionSessionId: String, val stompSessionId: String, val replyId: String)
}
