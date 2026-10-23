package com.heymoa.transcription.presentation.ws

import org.slf4j.LoggerFactory
import org.springframework.data.redis.connection.Message
import org.springframework.data.redis.connection.MessageListener
import org.springframework.stereotype.Component

/** 탈퇴 알림(`UserAccessRevocation.CHANNEL`)을 받아 이 인스턴스의 그 사용자 소켓을 닫는다(PRO-69, APP-1378). */
@Component
class UserRevocationSocketCloser(private val sockets: TranscriptionSocketRegistry) : MessageListener {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun onMessage(message: Message, pattern: ByteArray?) {
        val userId = String(message.body)
        val closed = sockets.closeUser(userId)
        if (closed > 0) log.info("WebSocket 접근 차단 종료 완료: userId={}, count={}", userId, closed)
    }
}
