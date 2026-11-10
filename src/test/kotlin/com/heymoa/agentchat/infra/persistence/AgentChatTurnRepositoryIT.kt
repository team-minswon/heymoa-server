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

/**
 * **불변식이 사는 자리가 SQL인지**를 보는 검사다.
 *
 * 이 표는 취소·워치독·릴레이 셋이 같은 행을 노리는 것이 기본값이라, 로드 → 검사 → 저장이
 * 원리적으로 안 통한다. 그 셋이 각자 엔티티를 로드하면 서로의 검사를 안 지나 last-write-wins가
 * 되고, 화면에 이미 그려진 완료가 실패로 뒤집힌다.
 */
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

    /**
     * `WAITING_APPROVAL`로 가는 정식 경로가 아직 없다(APP-487이 낸다). 그때까지 상태를 직접
     * 세워 「승인 대기도 이 규칙을 지나는가」를 확인한다.
     */
    private fun forceStatus(turnId: String, status: AgentChatTurnStatus) {
        jdbcTemplate.update("update agent_chat_turns set status = ? where id = ?", status.name, turnId)
    }

    /** 굳혔는가가 곧 terminal 이벤트 발행권이다. 둘 다 true면 화면에 실패와 취소가 둘 다 뜬다. */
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

    /** 승인 대기가 대화를 잠그는 유일한 탈출구다. `IN_PROGRESS`만 받으면 막다른 골목이 된다. */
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

    /** 워치독이 매 tick 보는 집합. 승인 대기도 본다 — 재개 응답이 유실된 턴의 답을 굳히는 손이 워치독뿐이다. */
    @Test
    fun `findAllLive 는 안 끝난 턴을 전부 준다`() {
        val running = startTurn(newChatId())
        val waiting = startTurn(newChatId())
        forceStatus(waiting, AgentChatTurnStatus.WAITING_APPROVAL)
        val done = startTurn(newChatId())
        repository.settle(done, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        assertThat(repository.findAllLive().map { it.id }).contains(running, waiting).doesNotContain(done)
    }

    /** 조회는 부분 인덱스를 타려고 상태를 리터럴로 적는다. 상태가 늘거나 바뀌면 여기서 갈라진 것이 드러난다. */
    @Test
    fun `findAllLive 가 고르는 상태는 LIVE 정의와 같다`() {
        val turnIdByStatus = AgentChatTurnStatus.entries.associateWith { status ->
            startTurn(newChatId()).also { forceStatus(it, status) }
        }

        val found = repository.findAllLive().map { it.id }.toSet()

        val picked = turnIdByStatus.filterValues { it in found }.keys
        assertThat(picked).containsExactlyInAnyOrderElementsOf(AgentChatTurnStatus.LIVE)
    }

    /** 카드를 다시 굳히면 카드까지의 행이 두 벌이 된다. 승인 대기로 가는 길은 실행에서뿐이다. */
    @Test
    fun `승인 대기 턴을 다시 승인 대기로 굳힐 수 없다`() {
        val turnId = startTurn(newChatId())
        forceStatus(turnId, AgentChatTurnStatus.WAITING_APPROVAL)

        assertThat(repository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())).isFalse()
    }

    /** 화면이 「앞 답이 실패했다」 배너를 그리는 근거다. */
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

    /** **대화 기록이 실행 기록보다 오래 산다.** CASCADE 로 두면 실행 정리가 대화 내용을 지운다. */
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

    /** 새 server 가 쓴 코드를 구 server 로 롤백해 읽어도 조회가 터지지 않는다(APP-857). */
    @Test
    fun `모르는 실패 코드는 UPSTREAM_ERROR 로 읽는다`() {
        val turnId = startTurn(newChatId())
        repository.settle(turnId, AgentChatTurnStatus.FAILED, TurnFailureCode.UPSTREAM_ERROR, Instant.now())
        jdbcTemplate.update("update agent_chat_turns set failure_code = ? where id = ?", "FROM_THE_FUTURE", turnId)

        assertThat(requireNotNull(repository.findById(turnId)).failureCode).isEqualTo(TurnFailureCode.UPSTREAM_ERROR)
    }
}
