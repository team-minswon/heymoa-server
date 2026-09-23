package com.heymoa.note.presentation.ws

import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.stomp.NoteTopicSocket
import com.heymoa.support.stomp.TranscriptionSocketClient
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.messaging.simp.SimpMessagingTemplate
import java.time.Duration
import java.util.UUID

class NoteTopicSubscriptionInterceptorApiTest(
    private val fixtures: Fixtures,
    private val socketClient: TranscriptionSocketClient,
    private val messagingTemplate: SimpMessagingTemplate,
) : AbstractApiTest() {
    @Test
    fun `같은 사용자의 두 연결 중 거절된 연결만 구독 피드백을 받는다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = fixture.noteId
        val cookie = "${cookieName()}=${accessToken(fixture.user)}"

        socketClient.subscribeNoteTopic(noteId, cookie).use { first ->
            socketClient.subscribeNoteTopic(noteId, cookie).use { second ->
                awaitBothSubscriptions(first, second, noteId)

                // 둘 다 유효한 첫 구독을 유지한 채 둘째 연결만 중복 SUBSCRIBE를 보낸다.
                second.subscribeAgain(noteId)

                val rejected = second.pollSubscriptionFeedback(Duration.ofSeconds(3))
                assertThat(rejected).isNotNull()
                assertThat(rejected!!.path("type").asString()).isEqualTo("subscription.rejected")
                assertThat(rejected.path("noteId").asString()).isEqualTo(noteId)
                assertThat(rejected.path("reason").asString()).isEqualTo("ALREADY_SUBSCRIBED")
                assertThat(first.pollSubscriptionFeedback(Duration.ofSeconds(1))).isNull()
            }
        }
    }

    private fun awaitBothSubscriptions(first: NoteTopicSocket, second: NoteTopicSocket, noteId: String) {
        val deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos()
        var firstReady = false
        var secondReady = false
        while (System.nanoTime() < deadline && (!firstReady || !secondReady)) {
            val nonce = UUID.randomUUID().toString()
            messagingTemplate.convertAndSend(
                "/topic/notes/$noteId",
                mapOf("type" to "test.note-topic.ready", "nonce" to nonce) as Any,
            )
            if (!firstReady) {
                firstReady = first.pollControl({ it.path("nonce").asString() == nonce }, Duration.ofMillis(50)) != null
            }
            if (!secondReady) {
                secondReady =
                    second.pollControl({ it.path("nonce").asString() == nonce }, Duration.ofMillis(50)) != null
            }
        }
        assertThat(firstReady).isTrue()
        assertThat(secondReady).isTrue()
    }
}
