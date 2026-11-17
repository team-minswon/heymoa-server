package com.heymoa.transcription.presentation.ws

import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.shared.domain.BaseException
import com.heymoa.transcription.application.TranscriptionAttachmentSink
import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.application.dto.ReconnectReason
import com.heymoa.transcription.application.dto.ReconnectReport
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.application.exception.NotSessionOwnerException
import com.heymoa.transcription.application.exception.SessionHeldByAnotherDeviceException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.presentation.ws.dto.TranscriptionServerMessage
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.messaging.converter.MessageConversionException
import org.springframework.messaging.handler.annotation.DestinationVariable
import org.springframework.messaging.handler.annotation.Header
import org.springframework.messaging.handler.annotation.MessageExceptionHandler
import org.springframework.messaging.handler.annotation.MessageMapping
import org.springframework.messaging.handler.annotation.Payload
import org.springframework.messaging.simp.SimpMessageHeaderAccessor
import org.springframework.messaging.simp.SimpMessageType
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.stereotype.Controller
import org.springframework.web.socket.messaging.SessionDisconnectEvent
import java.security.Principal
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Controller
class TranscriptionStompController(
    private val streamHandler: TranscriptionStreamHandler,
    private val messagingTemplate: SimpMessagingTemplate,
    private val socketRegistry: TranscriptionSocketRegistry,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val connections = ConcurrentHashMap<String, Connection>()

    /** `resendFromSeq` 는 브라우저가 아직 들고 있는 가장 앞 번호이고 그 앞은 브라우저가 지웠습니다. `reconnectReason`·`disconnectedMs`·`pendingChunks` 는 로그에만 씁니다. */
    @MessageMapping("/transcription-sessions/{sessionId}/connect")
    fun connect(
        @DestinationVariable sessionId: String,
        @Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) stompSessionId: String,
        @Header("reply-id", required = false) replyId: String?,
        @Header(CLIENT_INSTANCE_ID_HEADER, required = false) clientInstanceId: String?,
        @Header(RESEND_FROM_SEQ_HEADER, required = false) resendFromSeq: String?,
        principal: Principal,
        @Header(RECONNECT_REASON_HEADER, required = false) reconnectReason: String? = null,
        @Header(DISCONNECTED_MS_HEADER, required = false) disconnectedMs: String? = null,
        @Header(PENDING_CHUNKS_HEADER, required = false) pendingChunks: String? = null,
    ) {
        val normalizedReplyId = replyId?.let { runCatching { UUID.fromString(it).toString() }.getOrNull() }
        if (normalizedReplyId == null) {
            log.info(
                "전사 STOMP 접속 거절: userId={}, sessionId={}, stompSessionId={}, reason=invalid_reply_id",
                principal.name,
                sessionId,
                stompSessionId,
            )
            return
        }
        val connection = Connection(sessionId, stompSessionId, normalizedReplyId)
        val existing = connections.putIfAbsent(stompSessionId, connection)
        if (existing != null) {
            log.warn(
                "전사 STOMP 중복 접속 거절: userId={}, stompSessionId={}, boundSessionId={}, requestedSessionId={}",
                principal.name,
                stompSessionId,
                existing.transcriptionSessionId,
                sessionId,
            )
            streamHandler.clientProtocolError(existing.transcriptionSessionId, stompSessionId)
            return
        }

        try {
            streamHandler.attach(
                principal.name,
                sessionId,
                clientInstanceId?.takeIf { it.isNotBlank() }?.take(CLIENT_INSTANCE_ID_MAX_LENGTH),
                resendFromSeq?.toIntOrNull()?.takeIf { it >= 0 },
                stompSessionId,
                SocketSink(connection),
                reconnectReport(
                    reconnectReason,
                    disconnectedMs,
                    pendingChunks,
                    socketRegistry.openedAt(stompSessionId),
                ),
            )
        } catch (exception: Exception) {
            connections.remove(stompSessionId, connection)
            if (exception is BaseException) {
                log.warn(
                    "전사 STOMP 부착 거절: userId={}, sessionId={}, stompSessionId={}, exception={}",
                    principal.name,
                    sessionId,
                    stompSessionId,
                    exception.javaClass.simpleName,
                )
            } else {
                log.error(
                    "전사 STOMP 부착 실패: userId={}, sessionId={}, stompSessionId={}",
                    principal.name,
                    sessionId,
                    stompSessionId,
                    exception,
                )
            }
            send(connection, errorFor(exception))
        }
    }

    private fun reconnectReport(
        reason: String?,
        disconnectedMs: String?,
        pendingChunks: String?,
        socketOpenedAt: Instant?,
    ) = ReconnectReport(
        ReconnectReason.parse(reason),
        disconnectedMs?.toLongOrNull()?.takeIf { it in 0..MAX_DISCONNECTED_MS },
        pendingChunks?.toIntOrNull()?.takeIf { it in 0..MAX_PENDING_CHUNKS },
        socketOpenedAt,
    )

    private fun errorFor(exception: Exception): TranscriptionStreamEvent.Error = when (exception) {
        is SessionHeldByAnotherDeviceException -> TranscriptionStreamEvent.Error(
            TranscriptionStreamEvent.Code.SESSION_NOT_CONNECTABLE,
            "다른 기기에서 녹음 중입니다.",
        )

        is NotSessionOwnerException -> TranscriptionStreamEvent.Error(
            TranscriptionStreamEvent.Code.NOT_SESSION_OWNER,
            "이 녹음을 시작한 기기에서만 조작할 수 있습니다.",
        )

        is MeetingAlreadyEndedException -> TranscriptionStreamEvent.Error(
            TranscriptionStreamEvent.Code.SESSION_NOT_CONNECTABLE,
            "회의가 끝나 이 녹음을 더 받을 수 없습니다.",
            TranscriptionStreamEvent.Reason.MEETING_ENDED,
        )

        is TranscriptionSessionNotActiveException -> TranscriptionStreamEvent.Error(
            TranscriptionStreamEvent.Code.SESSION_NOT_CONNECTABLE,
            "이미 끝난 녹음입니다.",
            TranscriptionStreamEvent.Reason.SESSION_CLOSED,
        )

        is BaseException -> TranscriptionStreamEvent.Error(
            TranscriptionStreamEvent.Code.SESSION_NOT_CONNECTABLE,
            "연결할 수 있는 전사 세션이 아닙니다.",
        )

        else -> TranscriptionStreamEvent.Error(
            TranscriptionStreamEvent.Code.STT_CONNECTION_FAILED,
            "실시간 전사 서버에 연결하지 못했습니다.",
        )
    }

    @MessageMapping("/transcription-sessions/{sessionId}/audio")
    fun audio(
        @DestinationVariable sessionId: String,
        @Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) stompSessionId: String,
        @Header(CHUNK_SEQ_HEADER, required = false) chunkSeq: String?,
        @Header(CAPTURE_SAMPLES_HEADER, required = false) captureSamples: String?,
        @Payload(required = false) audio: ByteArray?,
    ) {
        val payload = audio ?: byteArrayOf()
        withBoundConnection(stompSessionId, sessionId) {
            val position = parsePosition(chunkSeq, captureSamples)
            if (position == null) {
                log.warn(
                    "전사 STOMP 조각 거절: sessionId={}, chunkSeq={}, captureSamples={}, reason=missing_coordinates",
                    sessionId,
                    chunkSeq,
                    captureSamples,
                )
                streamHandler.invalidAudioFrame(
                    sessionId,
                    stompSessionId,
                    "chunkSeq=$chunkSeq, captureSamples=$captureSamples",
                )
                return@withBoundConnection
            }
            streamHandler.receiveAudio(sessionId, stompSessionId, position.first, position.second, payload)
        }
    }

    /** 브라우저가 보낸 마지막 조각 번호를 싣습니다. 하나도 못 보냈으면 `-1` 입니다. */
    @MessageMapping("/transcription-sessions/{sessionId}/stop")
    fun stop(
        @DestinationVariable sessionId: String,
        @Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) stompSessionId: String,
        @Payload(required = false) command: StopCommand?,
    ) {
        withBoundConnection(stompSessionId, sessionId) {
            streamHandler.stop(sessionId, stompSessionId, command?.finalChunkSeq ?: NO_CHUNK_SENT)
        }
    }

    @MessageExceptionHandler(MessageConversionException::class)
    fun unreadableCommand(
        @Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) stompSessionId: String,
        exception: MessageConversionException,
    ) {
        val connection = connections[stompSessionId]
        log.info(
            "전사 STOMP 명령 거절: sessionId={}, stompSessionId={}, exception={}, reason=unreadable_body",
            connection?.transcriptionSessionId,
            stompSessionId,
            exception.javaClass.simpleName,
        )
        connection ?: return
        send(
            connection,
            TranscriptionStreamEvent.Error(
                TranscriptionStreamEvent.Code.INVALID_CLIENT_MESSAGE,
                "읽을 수 없는 STOMP message입니다.",
            ),
        )
    }

    private fun parsePosition(chunkSeq: String?, captureSamples: String?): Pair<Int, Long>? {
        val seq = chunkSeq?.toIntOrNull() ?: return null
        val samples = captureSamples?.toLongOrNull() ?: return null
        if (seq < 0 || samples < 0) return null
        return seq to samples
    }

    @EventListener
    fun disconnect(event: SessionDisconnectEvent) {
        val stompSessionId = event.sessionId
        val connection = connections.remove(stompSessionId) ?: return
        log.debug(
            "전사 STOMP 세션 해제: sessionId={}, stompSessionId={}",
            connection.transcriptionSessionId,
            stompSessionId,
        )
        streamHandler.detach(connection.transcriptionSessionId, stompSessionId)
    }

    private fun withBoundConnection(stompSessionId: String, transcriptionSessionId: String, action: () -> Unit) {
        val connection = connections[stompSessionId] ?: return
        if (connection.transcriptionSessionId != transcriptionSessionId) {
            log.warn(
                "전사 STOMP 세션 불일치 거절: stompSessionId={}, boundSessionId={}, requestedSessionId={}",
                stompSessionId,
                connection.transcriptionSessionId,
                transcriptionSessionId,
            )
            streamHandler.clientProtocolError(connection.transcriptionSessionId, stompSessionId)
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

    data class StopCommand(val type: String? = null, val finalChunkSeq: Int = NO_CHUNK_SENT)

    private inner class SocketSink(private val connection: Connection) : TranscriptionAttachmentSink {
        override fun emit(event: TranscriptionStreamEvent) {
            send(connection, event)
        }

        override fun close() {
            connections.remove(connection.stompSessionId, connection)
            socketRegistry.close(connection.stompSessionId)
        }
    }

    private data class Connection(val transcriptionSessionId: String, val stompSessionId: String, val replyId: String)

    companion object {
        private const val CHUNK_SEQ_HEADER = "chunkSeq"
        private const val CAPTURE_SAMPLES_HEADER = "captureSamples"
        private const val CLIENT_INSTANCE_ID_HEADER = "clientInstanceId"
        private const val RESEND_FROM_SEQ_HEADER = "resendFromSeq"
        private const val RECONNECT_REASON_HEADER = "reconnectReason"
        private const val DISCONNECTED_MS_HEADER = "disconnectedMs"
        private const val PENDING_CHUNKS_HEADER = "pendingChunks"

        private const val CLIENT_INSTANCE_ID_MAX_LENGTH = 64

        private const val MAX_DISCONNECTED_MS = 86_400_000L

        private const val MAX_PENDING_CHUNKS = 100_000

        const val NO_CHUNK_SENT = -1
    }
}
