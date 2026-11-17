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

@Component
class TranscriptionSocketRegistry(private val clock: Clock) {
    private val sessions = ConcurrentHashMap<String, WebSocketSession>()
    private val openedAt = ConcurrentHashMap<String, Instant>()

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

    fun openedAt(socketId: String): Instant? = openedAt[socketId]

    /** 마지막 말은 아웃바운드 채널의 다른 스레드가 써서, 곧바로 닫으면 닫힘이 먼저 나갑니다. 그래서 [CLOSE_GRACE] 뒤에 닫습니다. */
    fun close(socketId: String) {
        val session = sessions[socketId] ?: return
        Thread.ofVirtual().name("transcription-socket-close").start {
            Thread.sleep(CLOSE_GRACE)
            runCatching { session.close(CloseStatus.GOING_AWAY) }
        }
    }

    fun closeUser(userId: String): Int {
        val owned = sessions.values.filter { it.principal?.name == userId }
        owned.forEach { runCatching { it.close(CloseStatus.POLICY_VIOLATION) } }
        return owned.size
    }

    private companion object {
        val CLOSE_GRACE: Duration = Duration.ofMillis(500)
    }
}
