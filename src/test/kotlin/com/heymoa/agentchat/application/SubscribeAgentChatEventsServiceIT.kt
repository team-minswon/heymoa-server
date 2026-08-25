package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.EVENT_STREAM_RESYNC
import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

/**
 * 순서 셋이 이 서비스의 전부다 — **① 큐에 붙는다 → ② 로그를 읽는다 → ③ 계획을 낸다.**
 * ①이 ②보다 먼저가 아니면 그 틈의 프레임이 로그에도 큐에도 안 들어가 **통째로 샌다.**
 */
class SubscribeAgentChatEventsServiceIT(
    private val service: SubscribeAgentChatEventsService,
    private val eventPublishHandler: AgentChatEventPublishHandler,
    private val startHandler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private fun chat(): Pair<MemberWithNote, String> {
        val f = fixtures.memberWithNote()
        return f to requireNotNull(
            agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, null)).id,
        )
    }

    @Test
    fun `남의 대화면 스트림을 반쯤 열지 않고 거절한다`() {
        val (_, chatId) = chat()
        val other = fixtures.memberWithNote()

        assertThatThrownBy { service(other.userId, chatId, 0) }
            .isInstanceOf(AgentChatNotFoundException::class.java)
    }

    @Test
    fun `커서보다 큰 것만 재생한다`() {
        val (f, chatId) = chat()
        startHandler.start(f.userId, chatId, "질문", emptyList())
        repeat(3) { eventPublishHandler.publish(chatId, "token", """{"delta":"안"}""") }
        eventPublishHandler.flushPending(chatId)

        service(f.userId, chatId, 1).use { stream ->
            assertThat(stream.replay.map { it.seq }).containsExactly(2L, 3L)
            assertThat(stream.drainThrough).isEqualTo(3L)
        }
    }

    @Test
    fun `커서가 없으면 로그에 남은 것을 처음부터 준다`() {
        val (f, chatId) = chat()
        startHandler.start(f.userId, chatId, "질문", emptyList())
        eventPublishHandler.publish(chatId, "token", """{"delta":"안"}""")
        eventPublishHandler.flushPending(chatId)

        service(f.userId, chatId, 0).use { stream ->
            assertThat(stream.replay.map { it.seq }).containsExactly(1L)
        }
    }

    /**
     * **아무 말 없이 이어 붙이는 것이 제일 나쁜 실패다** — 오류가 없어서 아무도 모른다.
     * 바닥 아래에서 붙으면 `stream_resync` 가 **먼저** 나가고 그 프레임의 번호가 바닥이다.
     */
    @Test
    fun `바닥 아래에서 붙으면 stream_resync 가 먼저 나간다`() {
        val (f, chatId) = chat()
        startHandler.start(f.userId, chatId, "질문", emptyList())
        // 앞을 버려 바닥을 올린다. **버려지는 것은 확정된 턴의 프레임뿐**이라 종료 프레임
        // 앞쪽을 그만큼 채워 둔다 — 하나만 끼우면 딱 하나만 버려진다.
        repeat(999) { eventPublishHandler.publish(chatId, "token", "{}") }
        eventPublishHandler.publish(chatId, "message_end", """{"messageId":"m1"}""")
        repeat(InMemoryAgentChatEventLog.SETTLED_EVENTS_KEPT + 5) {
            eventPublishHandler.publish(chatId, "token", "{}")
        }
        eventPublishHandler.flushPending(chatId)

        service(f.userId, chatId, 1).use { stream ->
            val first = stream.replay.first()
            assertThat(first.name).isEqualTo(EVENT_STREAM_RESYNC)
            // 뜻이 전부 id 줄에 있다 — payload 는 비어 있고 그 번호가 바닥이다.
            assertThat(first.data).isEqualTo("{}")
            assertThat(first.seq).isGreaterThan(1L)
            assertThat(stream.replay.drop(1).first().seq).isGreaterThan(first.seq)
        }
    }

    /** 커서가 바닥 위면 재생으로 메울 수 있다. 말할 것이 없다. */
    @Test
    fun `바닥 위에서 붙으면 stream_resync 가 없다`() {
        val (f, chatId) = chat()
        startHandler.start(f.userId, chatId, "질문", emptyList())
        eventPublishHandler.publish(chatId, "token", "{}")
        eventPublishHandler.flushPending(chatId)

        service(f.userId, chatId, 0).use { stream ->
            assertThat(stream.replay.map { it.name }).doesNotContain(EVENT_STREAM_RESYNC)
        }
    }

    @Test
    fun `도는 턴이 있으면 연결을 열어 둔다`() {
        val (f, chatId) = chat()
        startHandler.start(f.userId, chatId, "질문", emptyList())

        service(f.userId, chatId, 0).use { assertThat(it.keepOpen).isTrue() }
    }

    /**
     * **승인 대기는 이 자리에서 「도는 턴」이 아니다.** 다음 프레임이 승인 요청의 응답으로
     * 오므로 이 연결로 올 것이 원리적으로 없고, 열어 두면 답 안 한 카드마다 구독이 절대
     * 상한 30분까지 살아 하트비트가 화면의 재연결을 막는다.
     */
    @Test
    fun `승인 대기 중이면 연결을 안 열어 둔다`() {
        val (f, chatId) = chat()
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())

        service(f.userId, chatId, 0).use { assertThat(it.keepOpen).isFalse() }
    }

    @Test
    fun `도는 턴이 없으면 밀린 것만 주고 닫는다`() {
        val (f, chatId) = chat()

        service(f.userId, chatId, 0).use { assertThat(it.keepOpen).isFalse() }
    }

    /** 재생 안에 종료 프레임이 있으면 그 뒤에 올 것이 없다. */
    @Test
    fun `재생에 종료 프레임이 있으면 안 열어 둔다`() {
        val (f, chatId) = chat()
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        eventPublishHandler.publish(chatId, "message_end", """{"messageId":"m1"}""")
        turnRepository.settle(turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        service(f.userId, chatId, 0).use { assertThat(it.keepOpen).isFalse() }
    }

    /**
     * ①이 ②보다 먼저인 것을 **구독이 이미 붙어 있다**로 확인한다. 서비스가 돌아온 뒤에
     * 발행한 것이 이 구독에 오면 붙기가 읽기보다 앞섰다는 뜻이다.
     */
    @Test
    fun `계획을 받은 시점에 구독이 이미 붙어 있다`() {
        val (f, chatId) = chat()
        startHandler.start(f.userId, chatId, "질문", emptyList())

        service(f.userId, chatId, 0).use { stream ->
            eventPublishHandler.publish(chatId, "token", """{"delta":"안"}""")

            assertThat(stream.subscription.poll(Duration.ofSeconds(2))).isNotNull()
        }
    }

    /** 거절이든 실패든 구독을 떼야 한다. 안 떼면 보관 만료 청소가 그 대화를 영영 건너뛴다. */
    @Test
    fun `대화가 없으면 구독을 안 남긴다`() {
        val other = fixtures.memberWithNote()

        assertThatThrownBy { service(other.userId, "0K9GVJT2C4Q2A", 0) }
            .isInstanceOf(AgentChatNotFoundException::class.java)
    }

    /** 탭 둘이 같은 대화에 붙어도 서로의 재생을 안 지운다. */
    @Test
    fun `탭 둘이 같은 재생을 각자 받는다`() {
        val (f, chatId) = chat()
        startHandler.start(f.userId, chatId, "질문", emptyList())
        eventPublishHandler.publish(chatId, "token", """{"delta":"안"}""")
        eventPublishHandler.flushPending(chatId)

        service(f.userId, chatId, 0).use { first ->
            service(f.userId, chatId, 0).use { second ->
                assertThat(first.replay.map { it.seq }).isEqualTo(second.replay.map { it.seq })

                eventPublishHandler.publish(chatId, "token", """{"delta":"녕"}""")

                assertThat(first.subscription.poll(Duration.ofSeconds(2))).isNotNull()
                assertThat(second.subscription.poll(Duration.ofSeconds(2))).isNotNull()
            }
        }
    }

    /** 재생 뒤에 온 취소도 이 연결로 온다 — 열어 뒀기 때문이다. */
    @Test
    fun `열어 둔 연결로 뒤이은 취소가 온다`() {
        val (f, chatId) = chat()
        startHandler.start(f.userId, chatId, "질문", emptyList())

        service(f.userId, chatId, 0).use { stream ->
            assertThat(stream.keepOpen).isTrue()

            eventPublishHandler.publish(chatId, "turn_cancelled", """{"turnId":"t1"}""")

            val received = stream.subscription.poll(Duration.ofSeconds(2))
            assertThat(requireNotNull(received).name).isEqualTo("turn_cancelled")
        }
    }
}
