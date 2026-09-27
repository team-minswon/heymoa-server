package com.heymoa.transcription.presentation.ws

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.WebSocketHandler
import org.springframework.web.socket.WebSocketSession
import java.time.Instant

class TranscriptionSocketRegistryTest :
    DescribeSpec({
        // 재부착 체감 시간의 서버 몫은 소켓이 열린 때부터다. STOMP connect 가 온 때부터 재면 CONNECT 왕복이 빠진다
        it("소켓이 열린 시각을 닫힐 때까지 들고 있는다") {
            val registry = TranscriptionSocketRegistry()
            val decorated = registry.decorate(mockk<WebSocketHandler>(relaxed = true))
            val session = mockk<WebSocketSession> { every { id } returns "socket-1" }

            val before = Instant.now()
            decorated.afterConnectionEstablished(session)
            val after = Instant.now()

            val opened = registry.openedAt("socket-1")!!
            (opened in before..after) shouldBe true

            decorated.afterConnectionClosed(session, CloseStatus.NORMAL)
            registry.openedAt("socket-1").shouldBeNull()
        }
    })
