package com.heymoa.transcription.presentation.ws

import org.slf4j.LoggerFactory
import org.springframework.data.redis.connection.Message
import org.springframework.data.redis.connection.MessageListener
import org.springframework.stereotype.Component

@Component
class UserRevocationSocketCloser(private val sockets: TranscriptionSocketRegistry) : MessageListener {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun onMessage(message: Message, pattern: ByteArray?) {
        val userId = String(message.body)
        val closed = sockets.closeUser(userId)
        if (closed > 0) log.info("WebSocket 접근 차단 종료 완료: userId={}, count={}", userId, closed)
    }
}
