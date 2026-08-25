package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.AgentChatMessageJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.mockserver.MockServers
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * **행위자 여섯이 같은 턴을 노린다** — 릴레이 · 취소 · 워치독 · 구독 펌프 · 새 질문 · 승인.
 * 낱개 검사는 각자를 보지만, 이 표의 실패는 대부분 **둘이 겹칠 때** 난다.
 *
 * 여기서 지키는 것은 둘이다.
 * 1. **terminal 프레임이 정확히 한 번** 나간다 — 두 벌이면 화면에 실패와 취소가 둘 다 뜬다
 * 2. **밖에서 끝난 턴 위로 아무것도 안 쌓인다** — 쌓이면 히스토리엔 답이 있는데 배너는 실패다
 */
class AgentChatTurnConcurrencyIT(
    private val relayService: RelayAgentChatMessageService,
    private val cancelService: CancelAgentChatTurnService,
    private val failStaleService: FailStaleAgentChatTurnsService,
    private val startHandler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val eventBuffer: AgentChatEventBuffer,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val messageJpaRepository: AgentChatMessageJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private val server get() = MockServers.ai

    private fun newChat(f: MemberWithNote): String =
        requireNotNull(agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, null)).id)

    /**
     * **구독을 먼저 붙인다.** 끝난 뒤에 붙으면 아무것도 안 온다 — 종료 프레임 뒤부터 재생하는
     * 것이 설계다(끝난 턴의 것을 다음 턴에 물려주면 그 스트림이 앞 답을 재생하고 닫힌다).
     */
    private fun watch(chatId: String): AgentChatEventBuffer.Subscription = eventBuffer.subscribe(chatId)

    private fun AgentChatEventBuffer.Subscription.names(): List<String> =
        use { generateSequence { it.poll(Duration.ZERO) }.map { event -> event.name }.toList() }

    private fun sse(body: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)

    private val completedStream =
        "event: token\ndata: {\"delta\":\"안\"}\n\n" +
            "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"안녕하세요\"}\n\n"

    /**
     * **응답을 못 받은 전송의 재시도**가 정확히 이 모양이다 — 같은 질문이 거의 동시에 두 번
     * 들어온다. 사전 확인(`findLiveByChatId`)을 둘 다 지나가면 유니크 인덱스가 하나를
     * 막는데, 그 위반을 409로 못 바꾸면 **500이 나가고 화면은 「이어받아라」를 못 읽는다.**
     */
    @Test
    fun `첫 질문이 동시에 둘 들어와도 하나만 서고 다른 하나는 409다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures = (1..2).map {
                pool.submit(
                    Callable {
                        gate.await()
                        runCatching { startHandler.start(f.userId, chatId, "질문", emptyList()) }
                    },
                )
            }
            gate.countDown()
            val results = futures.map { it.get(20, TimeUnit.SECONDS) }

            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            // **500이 아니라 409여야 한다.** 그래야 화면이 재진입으로 읽는다.
            val failure = results.single { it.isFailure }.exceptionOrNull()
            assertThat(failure).isInstanceOf(AgentChatTurnInProgressException::class.java)
            // 도는 턴이 있으므로 그 id 를 알려 줄 수 있어야 한다.
            assertThat((failure as AgentChatTurnInProgressException).activeTurnId).isNotNull()

            // 막힌 쪽의 질문 행이 남으면 히스토리에 같은 질문이 두 번 그려진다.
            assertThat(messageJpaRepository.findAll().filter { it.chatId == chatId }).hasSize(1)
        } finally {
            pool.shutdownNow()
        }
    }

    /**
     * 취소가 먼저 굳혔다. 릴레이는 그 뒤에 끝나는데 — **자기 실패 프레임을 쏘면 안 된다.**
     * 쏘면 화면에 「중지됨」과 「실패」가 둘 다 뜬다.
     */
    @Test
    fun `취소가 먼저 굳히면 릴레이는 실패 프레임을 안 쏜다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        val watcher = watch(chatId)
        cancelService(f.userId, chatId, turnId)
        // 릴레이는 upstream 이 깨진 채로 끝난다 — 평소라면 turn_failed 를 쏠 상황이다.
        server.enqueue(MockResponse().setResponseCode(500))

        relayService.relay(f.userId, chatId, turnId, "질문", emptyList())

        assertThat(watcher.names().filter { it.startsWith("turn_") }).containsExactly("turn_cancelled")
        val row = requireNotNull(turnRepository.findById(turnId))
        assertThat(row.status).isEqualTo(AgentChatTurnStatus.CANCELLED)
        assertThat(row.failureCode).isNull()
    }

    /** 반대 방향. 릴레이가 먼저 실패로 굳혔으면 취소는 아무것도 안 쏜다. */
    @Test
    fun `릴레이가 먼저 굳히면 취소는 프레임을 안 쏜다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        val watcher = watch(chatId)
        server.enqueue(MockResponse().setResponseCode(500))
        relayService.relay(f.userId, chatId, turnId, "질문", emptyList())

        cancelService(f.userId, chatId, turnId)

        assertThat(watcher.names().filter { it.startsWith("turn_") }).containsExactly("turn_failed")
        assertThat(requireNotNull(turnRepository.findById(turnId)).status).isEqualTo(AgentChatTurnStatus.FAILED)
    }

    /**
     * 워치독이 「죽었다」고 판정해 걷은 뒤, 프로세스가 사실은 살아 있어 릴레이가 답을 들고
     * 돌아왔다. **그 답을 저장하면 안 된다** — 히스토리엔 답이 있는데 배너는 실패가 된다.
     */
    @Test
    fun `워치독이 걷은 턴 위로 릴레이가 답을 안 쓴다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        val watcher = watch(chatId)
        turnRepository.touch(turnId, Instant.now().minus(FailStaleAgentChatTurnsService.STALE_WINDOW).minusSeconds(60))
        assertThat(failStaleService()).isEqualTo(1)
        server.enqueue(sse(completedStream))

        relayService.relay(f.userId, chatId, turnId, "질문", emptyList())

        val contents = messageJpaRepository.findAll().filter { it.chatId == chatId }.map { it.content }
        assertThat(contents).containsExactly("질문")
        val row = requireNotNull(turnRepository.findById(turnId))
        assertThat(row.status).isEqualTo(AgentChatTurnStatus.FAILED)
        assertThat(row.failureCode).isEqualTo(TurnFailureCode.TURN_TIMEOUT)
        // 워치독이 이미 쐈으므로 릴레이가 또 쏘면 안 된다.
        assertThat(watcher.names().filter { it.startsWith("turn_") }).containsExactly("turn_failed")
    }

    /**
     * **멀티탭 팬아웃.** 구독자가 여럿이어도 릴레이는 하나다 — 이 분리가 풀어 주는 넷 중 하나라
     * 낱개 버퍼 검사 말고 실제 중계와 함께 확인한다.
     */
    @Test
    fun `탭이 둘이면 둘 다 같은 프레임을 처음부터 받는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        val tabA = eventBuffer.subscribe(chatId)
        val tabB = eventBuffer.subscribe(chatId)
        server.enqueue(sse(completedStream))

        relayService.relay(f.userId, chatId, turnId, "질문", emptyList())

        val received = listOf(tabA, tabB).map { tab ->
            tab.use { generateSequence { it.poll(Duration.ZERO) }.map { event -> event.name }.toList() }
        }
        assertThat(received[0]).containsExactly("token", "message_end")
        assertThat(received[1]).isEqualTo(received[0])
    }

    /**
     * 한 탭이 끊겨도 나머지가 굶으면 안 된다. **끊김은 그 구독만의 사실이다.**
     */
    @Test
    fun `한 탭이 떨어져도 남은 탭은 계속 받는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        val leaving = eventBuffer.subscribe(chatId)
        val staying = eventBuffer.subscribe(chatId)
        leaving.close()
        server.enqueue(sse(completedStream))

        relayService.relay(f.userId, chatId, turnId, "질문", emptyList())

        staying.use {
            assertThat(generateSequence { it.poll(Duration.ZERO) }.map { e -> e.name }.toList())
                .containsExactly("token", "message_end")
        }
    }

    /**
     * 답이 끝난 **직후** 중지를 누른 것. 제일 흔한 경합이고 **오류가 아니다** —
     * 오류로 내면 화면이 「중지가 실패했다」를 그려야 한다.
     */
    @Test
    fun `답이 끝난 직후의 중지는 조용히 성공한다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        server.enqueue(sse(completedStream))
        relayService.relay(f.userId, chatId, turnId, "질문", emptyList())

        val watcher = watch(chatId)
        cancelService(f.userId, chatId, turnId)

        assertThat(requireNotNull(turnRepository.findById(turnId)).status)
            .isEqualTo(AgentChatTurnStatus.COMPLETED)
        assertThat(watcher.names()).noneMatch { it == "turn_cancelled" }
        assertThat(messageJpaRepository.findAll().filter { it.chatId == chatId }.map { it.role })
            .containsExactly(AgentChatMessageRole.USER, AgentChatMessageRole.ASSISTANT)
    }

    /**
     * **버퍼는 대화 단위인데 스트림은 턴 단위다.** 첫 턴의 `message_end`가 버퍼에 남아 있으면,
     * 두 번째 질문의 구독이 그것을 먼저 받아 **첫 답을 재생하고 스트림을 닫는다.**
     *
     * 보관 시간이 5분이라 「방금 답을 받고 바로 다음 질문」이 정확히 이 모양이다 — 가장 흔한
     * 사용 순서다.
     */
    @Test
    fun `두 번째 턴의 구독이 첫 턴의 종료 프레임을 안 받는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val first = startHandler.start(f.userId, chatId, "첫 질문", emptyList()).turnId
        server.enqueue(sse(completedStream))
        relayService.relay(f.userId, chatId, first, "첫 질문", emptyList())

        // 두 번째 질문. 컨트롤러와 같은 순서로 — 턴을 세우고 구독을 붙인다.
        val second = startHandler.start(f.userId, chatId, "두 번째", emptyList()).turnId
        val subscription = eventBuffer.subscribe(chatId)
        server.enqueue(sse(completedStream))
        relayService.relay(f.userId, chatId, second, "두 번째", emptyList())

        val names = subscription.use { generateSequence { it.poll(Duration.ZERO) }.map { e -> e.name }.toList() }
        // 첫 턴의 것이 섞이면 message_end 가 둘이고, 펌프는 첫 번째에서 스트림을 닫는다.
        assertThat(names).containsExactly("token", "message_end")
    }

    /**
     * 대화가 사라진 뒤 릴레이가 끝났다. FK 가 턴을 이미 지웠으므로 **굳힐 대상이 없다** —
     * 여기서 터지면 턴 실행 스레드가 죽으면서 다음 턴이 그 슬롯을 못 쓴다.
     */
    @Test
    fun `대화가 지워진 뒤 릴레이가 끝나도 안 터진다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        server.enqueue(sse(completedStream))
        agentChatJpaRepository.deleteById(chatId)
        agentChatJpaRepository.flush()

        relayService.relay(f.userId, chatId, turnId, "질문", emptyList())

        assertThat(turnRepository.findById(turnId)).isNull()
    }
}
