package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

/**
 * 워치독이 없으면 프로세스가 죽은 뒤 `IN_PROGRESS`가 영원히 남고, 브라우저는 그것을
 * 「도는 턴이 있다」로 읽어 **영원히 도는 스피너**를 본다.
 */
class FailStaleAgentChatTurnsServiceIT(
    private val service: FailStaleAgentChatTurnsService,
    private val startHandler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val eventBuffer: AgentChatEventBuffer,
    private val eventPublishHandler: AgentChatEventPublishHandler,
    private val eventLog: AgentChatEventLog,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private fun newChat(f: MemberWithNote): String =
        requireNotNull(agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, null)).id)

    /** 진전이 오래 멈춘 턴. 프로세스가 죽어 릴레이가 touch 를 못 돈 상태를 흉내 낸다. */
    private fun staleTurn(): Pair<String, String> {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        turnRepository.touch(turnId, Instant.now().minus(FailStaleAgentChatTurnsService.STALE_WINDOW).minusSeconds(60))
        return chatId to turnId
    }

    /** **구독을 걷기 전에 붙인다.** 끝난 뒤에 붙으면 종료 프레임 뒤부터 재생하므로 안 온다. */
    private fun watch(chatId: String) = eventBuffer.subscribe(chatId)

    @Test
    fun `진전 없는 턴을 실패로 굳힌다`() {
        val (_, turnId) = staleTurn()

        assertThat(service()).isEqualTo(1)

        val row = requireNotNull(turnRepository.findById(turnId))
        assertThat(row.status).isEqualTo(AgentChatTurnStatus.FAILED)
        assertThat(row.failureCode).isEqualTo(TurnFailureCode.TURN_TIMEOUT)
    }

    /** 안 쏘면 붙어 있던 구독자가 하트비트만 받으며 절대 상한까지 스피너를 본다. */
    @Test
    fun `걷은 턴마다 turn_failed 를 쏜다`() {
        val (chatId, turnId) = staleTurn()
        val watcher = watch(chatId)

        service()

        val event = watcher.use { s -> generateSequence { s.poll(Duration.ZERO) }.toList() }
            .single { it.name == "turn_failed" }
        assertThat(event.data).contains(turnId).contains("TURN_TIMEOUT")
        // retryable 은 저장된 값이 아니라 **지금** 정책이다.
        assertThat(event.data).contains("\"retryable\":${TurnFailureCode.TURN_TIMEOUT.retryable}")
    }

    /** 판정 기준이 「마지막 진전 이후 경과」다. 총 실행 시간이면 오래 도는 정상 턴을 죽인다. */
    @Test
    fun `오래 도는 정상 턴은 안 죽인다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        turnRepository.touch(turnId, Instant.now())

        assertThat(service()).isZero()

        assertThat(requireNotNull(turnRepository.findById(turnId)).status)
            .isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    /** 걷은 뒤 화면이 「앞 답이 실패했다」를 그릴 수 있어야 한다. */
    @Test
    fun `걷은 뒤 도는 턴은 없고 마지막 턴은 실패다`() {
        val (chatId, turnId) = staleTurn()

        service()

        assertThat(turnRepository.findLiveByChatId(chatId)).isNull()
        assertThat(turnRepository.findLatestByChatId(chatId)?.id).isEqualTo(turnId)
    }

    /** 이미 확정된 턴을 다시 걷어 이벤트를 두 번 쏘면 화면에 실패가 둘 뜬다. */
    @Test
    fun `두 번 돌아도 같은 턴을 다시 안 걷는다`() {
        staleTurn()
        service()

        assertThat(service()).isZero()
    }

    /**
     * **승인 카드를 띄운 채 오래 나갔다 온 사람이 답의 앞부분을 잃으면 안 된다.** 구독은
     * 끊겨 있어도 재개할 때 그 앞이 필요하다 — 그래서 로그의 판정이 버퍼와 다르다.
     */
    @Test
    fun `도는 턴이 있는 대화의 로그는 조용해도 안 버린다`() {
        val (chatId, _) = liveTurn()
        eventPublishHandler.publish(chatId, "message_end", """{"messageId":"m1"}""")

        // 임계값을 미래로 줘서 「조용하다」를 만든다. 마지막 굳힘 시각을 뒤로 밀 수는 없다.
        // **여기서 보는 것은 실제 턴 행이다** — 단위 검사는 목이라 부분 인덱스 조건까지는 못 본다.
        eventLog.deleteSettledBefore(Instant.now().plusSeconds(60))

        assertThat(eventLog.maxSeq(chatId)).isEqualTo(1L)
    }

    @Test
    fun `도는 턴이 없고 조용한 대화의 로그를 걷는다`() {
        val (chatId, _) = staleTurn()
        // 워치독이 먼저 턴을 굳힌다 — 그 뒤에는 도는 턴이 없다.
        service()

        eventLog.deleteSettledBefore(Instant.now().plusSeconds(60))

        assertThat(eventLog.maxSeq(chatId)).isNull()
    }

    /** 방금 굳힌 대화는 tick 이 돌아도 안 걷힌다 — 「답이 끝나는 순간 새로고침」이 흔한 재접속이다. */
    @Test
    fun `방금 굳힌 대화의 로그는 tick 이 돌아도 남는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        eventPublishHandler.publish(chatId, "message_end", """{"messageId":"m1"}""")

        service()

        assertThat(eventLog.maxSeq(chatId)).isEqualTo(1L)
    }

    /**
     * **워치독이 걷은 턴의 `turn_failed` 도 로그에 굳는다.** 안 굳으면 그 사이 돌아온
     * 브라우저가 「실패했다」를 재생으로 못 받아 스피너가 남는다.
     */
    @Test
    fun `걷은 턴의 실패 프레임이 로그에 굳는다`() {
        val (chatId, _) = staleTurn()

        service()

        assertThat(eventLog.maxSeq(chatId)).isNotNull()
        assertThat(eventLog.readAfter(chatId, 0).events.map { it.name }).contains("turn_failed")
    }

    /** 진전이 살아 있는 턴. 걷히면 안 된다. */
    private fun liveTurn(): Pair<String, String> {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        return chatId to turnId
    }
}
