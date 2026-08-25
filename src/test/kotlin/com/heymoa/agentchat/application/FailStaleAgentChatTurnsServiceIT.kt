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
}
