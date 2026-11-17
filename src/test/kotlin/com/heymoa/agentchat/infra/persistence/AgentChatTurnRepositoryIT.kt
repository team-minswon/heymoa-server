package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.AgentChatMessageStore
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AgentChatTurnRepositoryIT(
    private val repository: AgentChatTurnRepository,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
    private val messageStore: AgentChatMessageStore,
) : AbstractIntegrationTest() {
    private fun newChatId(): String {
        val f = fixtures.memberWithNote()
        return requireNotNull(fixtures.agentChat(f.userId, f.workspaceId, "대화").id)
    }

    private fun startTurn(chatId: String): String = requireNotNull(repository.save(AgentChatTurn.start(chatId)).id)

    private fun forceStatus(turnId: String, status: AgentChatTurnStatus) {
        jdbcTemplate.update("update agent_chat_turns set status = ? where id = ?", status.name, turnId)
    }

    @Test
    fun `먼저 굳힌 쪽만 true 를 받는다`() {
        val turnId = startTurn(newChatId())
        val now = Instant.now()

        val first = repository.settle(turnId, AgentChatTurnStatus.CANCELLED, null, now)
        val second = repository.settle(turnId, AgentChatTurnStatus.FAILED, TurnFailureCode.TURN_TIMEOUT, now)

        assertThat(first).isTrue()
        assertThat(second).isFalse()
        assertThat(requireNotNull(repository.findById(turnId)).status).isEqualTo(AgentChatTurnStatus.CANCELLED)
    }

    @Test
    fun `취소와 워치독이 동시에 닿아도 굳히는 쪽은 하나다`() {
        val turnId = startTurn(newChatId())
        val results = runConcurrently(
            { repository.settle(turnId, AgentChatTurnStatus.CANCELLED, null, Instant.now()) },
            { repository.settle(turnId, AgentChatTurnStatus.FAILED, TurnFailureCode.TURN_TIMEOUT, Instant.now()) },
        )

        assertThat(results.count { it.getOrThrow() }).isEqualTo(1)
    }

    @Test
    fun `승인 대기 중인 턴도 굳힐 수 있다`() {
        val turnId = startTurn(newChatId())
        forceStatus(turnId, AgentChatTurnStatus.WAITING_APPROVAL)

        assertThat(repository.settle(turnId, AgentChatTurnStatus.CANCELLED, null, Instant.now())).isTrue()
    }

    @Test
    fun `대화당 도는 턴은 하나다`() {
        val chatId = newChatId()
        startTurn(chatId)

        assertThatThrownBy { startTurn(chatId) }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `확정된 턴은 자리를 비켜 준다`() {
        val chatId = newChatId()
        val first = startTurn(chatId)
        repository.settle(first, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        val second = startTurn(chatId)

        assertThat(repository.findLiveByChatId(chatId)?.id).isEqualTo(second)
    }

    @Test
    fun `findAllLive 는 안 끝난 턴을 전부 준다`() {
        val running = startTurn(newChatId())
        val waiting = startTurn(newChatId())
        forceStatus(waiting, AgentChatTurnStatus.WAITING_APPROVAL)
        val done = startTurn(newChatId())
        repository.settle(done, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        assertThat(repository.findAllLive().map { it.id }).contains(running, waiting).doesNotContain(done)
    }

    @Test
    fun `findAllLive 가 고르는 상태는 LIVE 정의와 같다`() {
        val turnIdByStatus = AgentChatTurnStatus.entries.associateWith { status ->
            startTurn(newChatId()).also { forceStatus(it, status) }
        }

        val found = repository.findAllLive().map { it.id }.toSet()

        val picked = turnIdByStatus.filterValues { it in found }.keys
        assertThat(picked).containsExactlyInAnyOrderElementsOf(AgentChatTurnStatus.LIVE)
    }

    @Test
    fun `승인 대기 턴을 다시 승인 대기로 굳힐 수 없다`() {
        val turnId = startTurn(newChatId())
        forceStatus(turnId, AgentChatTurnStatus.WAITING_APPROVAL)

        assertThat(repository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())).isFalse()
    }

    @Test
    fun `마지막 턴은 확정 여부와 무관하게 가장 최근 것이다`() {
        val chatId = newChatId()
        val first = startTurn(chatId)
        repository.settle(first, AgentChatTurnStatus.COMPLETED, null, Instant.now())
        val second = startTurn(chatId)
        repository.settle(second, AgentChatTurnStatus.FAILED, TurnFailureCode.UPSTREAM_ERROR, Instant.now())

        assertThat(repository.findLatestByChatId(chatId)?.id).isEqualTo(second)
        assertThat(repository.findLiveByChatId(chatId)).isNull()
    }

    @Test
    fun `턴을 지워도 메시지는 남고 turn_id 만 비워진다`() {
        val chatId = newChatId()
        val turnId = startTurn(chatId)
        messageStore.saveAndFlush(AgentChatMessage.createUser(chatId, turnId, "질문", emptyList()))

        jdbcTemplate.update("delete from agent_chat_turns where id = ?", turnId)

        val row = messageStore.findAll().single { it.chatId == chatId }
        assertThat(row.turnId).isNull()
        assertThat(row.content).isEqualTo("질문")
    }

    @Test
    fun `모르는 실패 코드는 UPSTREAM_ERROR 로 읽는다`() {
        val turnId = startTurn(newChatId())
        repository.settle(turnId, AgentChatTurnStatus.FAILED, TurnFailureCode.UPSTREAM_ERROR, Instant.now())
        jdbcTemplate.update("update agent_chat_turns set failure_code = ? where id = ?", "FROM_THE_FUTURE", turnId)

        assertThat(requireNotNull(repository.findById(turnId)).failureCode).isEqualTo(TurnFailureCode.UPSTREAM_ERROR)
    }
}
