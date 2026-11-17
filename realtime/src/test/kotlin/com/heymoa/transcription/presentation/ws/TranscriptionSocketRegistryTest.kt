package com.heymoa.transcription.presentation.ws

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.WebSocketHandler
import org.springframework.web.socket.WebSocketSession
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class TranscriptionSocketRegistryTest :
    DescribeSpec({
        it("소켓이 열린 시각을 닫힐 때까지 들고 있는다") {
            val opened = Instant.parse("2026-09-27T08:00:00Z")
            val registry = TranscriptionSocketRegistry(Clock.fixed(opened, ZoneOffset.UTC))
            val decorated = registry.decorate(mockk<WebSocketHandler>(relaxed = true))
            val session = mockk<WebSocketSession> { every { id } returns "socket-1" }

            decorated.afterConnectionEstablished(session)

            registry.openedAt("socket-1") shouldBe opened

            decorated.afterConnectionClosed(session, CloseStatus.NORMAL)
            registry.openedAt("socket-1").shouldBeNull()
        }
    })
