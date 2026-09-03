package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.AgentChatMessageJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 같은 턴을 노리는 손이 여럿이다 — 리더·취소·워치독·새 질문·승인. 굳히는 경합은 정산 검사가 보고,
 * 여기서는 **턴을 세우는 경합** 하나를 본다.
 */
class AgentChatTurnConcurrencyIT(
    private val startHandler: StartAgentChatTurnHandler,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val messageJpaRepository: AgentChatMessageJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private fun newChat(f: MemberWithNote): String =
        requireNotNull(agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, null)).id)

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
}
