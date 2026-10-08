package com.heymoa.config

import com.heymoa.agentchat.presentation.api.AgentChatStreamPump
import com.heymoa.shared.application.event.LoadBalancerDrainingEvent
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.stomp.NoteTopicSocket
import com.heymoa.support.stomp.TranscriptionSocketClient
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.test.util.ReflectionTestUtils
import java.time.Duration
import java.util.UUID

/** 단일 jar 에서 드레인 신호 한 번이 노트 구독 소켓 종료와 채팅 SSE 선제 종료 예약을 함께 일으킨다. */
class DrainSignalIT(
    private val fixtures: Fixtures,
    private val socketClient: TranscriptionSocketClient,
    private val events: ApplicationEventPublisher,
    private val pump: AgentChatStreamPump,
    private val messagingTemplate: SimpMessagingTemplate,
) : AbstractApiTest() {
    @Test
    fun `드레인 신호 한 번이 노트 구독 종료와 SSE 선제 종료 예약을 함께 일으킨다`() {
        val fixture = fixtures.memberWithNote()
        val cookie = "${cookieName()}=${accessToken(fixture.user)}"

        socketClient.subscribeNoteTopic(fixture.noteId, cookie).use { socket ->
            awaitSubscribed(socket, fixture.noteId)
            assertThat(ReflectionTestUtils.getField(pump, "closeWindow")).isNull()

            events.publishEvent(LoadBalancerDrainingEvent)

            assertThat(ReflectionTestUtils.getField(pump, "closeWindow")).isNotNull()
            // 노트 구독 소켓은 10초 창 안 난수 뒤에 닫힌다
            assertThat(socket.awaitClosed(Duration.ofSeconds(12))).isTrue()
        }
    }

    /** SUBSCRIBE 는 비동기로 허락된다. 토픽 메시지가 도착해야 구독이 등록된 것이다. */
    private fun awaitSubscribed(socket: NoteTopicSocket, noteId: String) {
        val deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos()
        while (System.nanoTime() < deadline) {
            val nonce = UUID.randomUUID().toString()
            messagingTemplate.convertAndSend(
                "/topic/notes/$noteId",
                mapOf("type" to "test.note-topic.ready", "nonce" to nonce) as Any,
            )
            if (socket.pollControl({ it.path("nonce").asString() == nonce }, Duration.ofMillis(50)) != null) return
        }
        error("노트 토픽 구독이 등록되지 않았습니다.")
    }
}
