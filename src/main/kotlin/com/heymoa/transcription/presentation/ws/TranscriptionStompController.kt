package com.heymoa.transcription.presentation.ws

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.common.domain.BaseException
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

    /**
     * 붙는다. 같은 사용자가 같은 세션에 다시 붙으면 새 쪽이 이기고 옛 소켓은 `superseded` 를 받고 닫힌다.
     *
     * `clientInstanceId` 는 이 SEND 프레임의 헤더다. 다른 기기가 녹음 중인지 가르는 데만 쓴다.
     * `resendFromSeq` 는 브라우저가 아직 들고 있는 가장 앞 번호다. 그 앞은 브라우저가 이미 지웠다.
     * `reconnectReason`·`disconnectedMs`·`pendingChunks` 는 **로그에만** 싣는다 (D-17). 신뢰 경계라 여기서 거른다.
     */
    @MessageMapping("/transcription-sessions/{sessionId}/connect")
    fun connect(
        @DestinationVariable sessionId: String,
        @Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) stompSessionId: String,
        @Header("reply-id") replyId: String,
        @Header(CLIENT_INSTANCE_ID_HEADER, required = false) clientInstanceId: String?,
        @Header(RESEND_FROM_SEQ_HEADER, required = false) resendFromSeq: String?,
        principal: Principal,
        @Header(RECONNECT_REASON_HEADER, required = false) reconnectReason: String? = null,
        @Header(DISCONNECTED_MS_HEADER, required = false) disconnectedMs: String? = null,
        @Header(PENDING_CHUNKS_HEADER, required = false) pendingChunks: String? = null,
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
            // 거절과 장애를 가른다. 거절을 장애 코드로 내면 화면이 원리적으로 안 되는 재연결을 돈다
            send(connection, errorFor(exception))
        }
    }

    /** 못 믿을 값은 버린다. 이유가 모르는 값이면 [ReconnectReason.UNKNOWN] 이라 로그에 원문이 안 실린다. */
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

        // 끊긴 사이 남이 회의를 끝냈다. 화면이 「회의가 끝나 이 기기에 남은 소리를 올리지 못했어요」를 말한다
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

        // 노트 접근이 막힌 경우도 여기다. **무엇이 없는지는 말하지 않는다** — 존재를 숨기는
        // REST 쪽 판단과 같다. 화면에게 필요한 것은 「재시도해도 같다」 하나다.
        is BaseException -> TranscriptionStreamEvent.Error(
            TranscriptionStreamEvent.Code.SESSION_NOT_CONNECTABLE,
            "연결할 수 있는 전사 세션이 아닙니다.",
        )

        else -> TranscriptionStreamEvent.Error(
            TranscriptionStreamEvent.Code.STT_CONNECTION_FAILED,
            "실시간 전사 서버에 연결하지 못했습니다.",
        )
    }

    /**
     * 조각이 **자기 자리를 싣는다** (APP-415·416).
     *
     * ```
     * chunkSeq        몇 번째인가   번호가 유실 판정의 유일한 근거다
     * captureSamples  언제인가      백그라운드로 못 잡은 20초는 번호로 안 보인다
     * ```
     *
     * RTP 가 시퀀스와 타임스탬프를 둘 다 싣는 것과 같은 이유다.
     */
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
                    "전사 STOMP 조각 좌표 누락: sessionId={}, chunkSeq={}, captureSamples={}",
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

    /**
     * `commit` 이 사라졌다 — 커밋 단위가 없어졌다. 종료는 이것 하나이고, 브라우저가 보낸
     * 마지막 조각 번호를 함께 싣는다. 서버가 받은 것과 대조해 봉인을 가른다.
     *
     * 하나도 못 보냈으면 `-1` 이다.
     */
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

    /**
     * 둘 다 있고 둘 다 수를 이룰 때만 받는다. 하나만 있으면 좌표가 반쪽이라 그 조각은
     * 어디에도 못 꽂는다 — 조용히 받아 두면 오브젝트가 엉뚱한 자리에 앉는다.
     */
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
            "전사 STOMP session 해제: sessionId={}, stompSessionId={}",
            connection.transcriptionSessionId,
            stompSessionId,
        )
        streamHandler.detach(connection.transcriptionSessionId, stompSessionId)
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

    /** `type` 은 web 이 싣지만 서버는 destination 으로 이미 안다. 받아만 두고 안 쓴다. */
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

        /** DB 열 폭. */
        private const val CLIENT_INSTANCE_ID_MAX_LENGTH = 64

        /** 하루. 그보다 긴 끊김은 이 세션에 다시 붙을 수 없으니 거짓이다. */
        private const val MAX_DISCONNECTED_MS = 86_400_000L

        /** 브라우저 버퍼 5분 30초가 100ms 조각으로 3,300개다. 넉넉히 둔다. */
        private const val MAX_PENDING_CHUNKS = 100_000

        /** 조각을 하나도 못 보냈다. 봉인이 이 값으로 「보낸 것이 없다」를 안다. */
        const val NO_CHUNK_SENT = -1
    }
}
