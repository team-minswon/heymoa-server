package com.heymoa.transcription.presentation.ws

import org.springframework.stereotype.Component
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.WebSocketHandler
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.handler.WebSocketHandlerDecorator
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * 서버가 소켓을 먼저 닫을 수 있게 열린 WebSocket 을 들고 있는다. STOMP session id 가 곧 WebSocket session id 다.
 *
 * 밀려난 부착(superseded)과 내려가는 서버(reattach)가 닫는다. 브라우저가 말을 듣고 스스로 닫기를 기다리면
 * 옛 소켓이 새 부착 옆에 살아 남는다.
 */
@Component
class TranscriptionSocketRegistry(private val clock: Clock) {
    private val sessions = ConcurrentHashMap<String, WebSocketSession>()
    private val openedAt = ConcurrentHashMap<String, Instant>()

    /** 이 인스턴스에 열린 소켓 수. 게이지가 읽는다. */
    val openCount: Int get() = sessions.size

    fun decorate(handler: WebSocketHandler): WebSocketHandler = object : WebSocketHandlerDecorator(handler) {
        override fun afterConnectionEstablished(session: WebSocketSession) {
            openedAt[session.id] = clock.instant()
            sessions[session.id] = session
            super.afterConnectionEstablished(session)
        }

        override fun afterConnectionClosed(session: WebSocketSession, closeStatus: CloseStatus) {
            sessions.remove(session.id)
            openedAt.remove(session.id)
            super.afterConnectionClosed(session, closeStatus)
        }
    }

    /** 재부착 체감 시간의 서버 몫이 여기서 시작한다. STOMP CONNECT 왕복도 사용자가 기다린 시간이다. */
    fun openedAt(socketId: String): Instant? = openedAt[socketId]

    /**
     * 마지막 말(superseded·reattach)은 아웃바운드 채널의 다른 스레드가 쓴다. 곧바로 닫으면 그 말보다 닫힘이
     * 먼저 나가서 [CLOSE_GRACE] 뒤에 닫는다.
     */
    fun close(socketId: String) {
        val session = sessions[socketId] ?: return
        Thread.ofVirtual().name("transcription-socket-close").start {
            Thread.sleep(CLOSE_GRACE)
            runCatching { session.close(CloseStatus.GOING_AWAY) }
        }
    }

    private companion object {
        val CLOSE_GRACE: Duration = Duration.ofMillis(500)
    }
}
