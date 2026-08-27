package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.support.AbstractIntegrationTest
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
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
    private val messageJpaRepository: AgentChatMessageJpaRepository,
) : AbstractIntegrationTest() {
    private fun newChatId(): String {
        val f = fixtures.memberWithNote()
        return requireNotNull(agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, "대화")).id)
    }

    private fun startTurn(chatId: String, startSeq: Long = 0): String =
        requireNotNull(repository.save(AgentChatTurn.start(chatId, startSeq)).id)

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
        val gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures = listOf(
                Callable {
                    gate.await()
                    repository.settle(turnId, AgentChatTurnStatus.CANCELLED, null, Instant.now())
                },
                Callable {
                    gate.await()
                    repository.settle(turnId, AgentChatTurnStatus.FAILED, TurnFailureCode.TURN_TIMEOUT, Instant.now())
                },
            ).map { pool.submit(it) }
            gate.countDown()

            assertThat(futures.count { it.get(10, TimeUnit.SECONDS) }).isEqualTo(1)
        } finally {
            pool.shutdownNow()
        }
    }

    /** 승인 대기가 대화를 잠그는 유일한 탈출구다. `IN_PROGRESS`만 받으면 막다른 골목이 된다. */
    @Test
    fun `승인 대기 중인 턴도 굳힐 수 있다`() {
        val turnId = startTurn(newChatId())
        forceStatus(turnId, AgentChatTurnStatus.WAITING_APPROVAL)

        assertThat(repository.settle(turnId, AgentChatTurnStatus.CANCELLED, null, Instant.now())).isTrue()
    }

    /** 0행이 곧 「밖에서 끝났다」다. 릴레이가 이 값을 보고 스스로 나간다 — 쿼리를 더 안 쓴다. */
    @Test
    fun `확정된 턴은 touch 가 0행이다`() {
        val turnId = startTurn(newChatId())
        assertThat(repository.touch(turnId, Instant.now())).isEqualTo(1)

        repository.settle(turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        assertThat(repository.touch(turnId, Instant.now())).isZero()
    }

    /**
     * 엔티티를 고쳐 저장하면 안 되는 이유가 여기 있다 — `@LastModifiedDate`는 **필드가 바뀔 때만**
     * 돈다. 같은 값으로 다시 저장하면 UPDATE 자체가 안 나가 `updated_at`이 안 밀리고, 워치독이
     * 「마지막 진전 이후」를 재는 근거가 통째로 사라진다.
     */
    @Test
    fun `touch 는 바뀐 필드가 없어도 updated_at 을 민다`() {
        val turnId = startTurn(newChatId())
        val before = requireNotNull(repository.findById(turnId)).updatedAt
        val later = before.plusSeconds(5)

        repository.touch(turnId, later)

        assertThat(requireNotNull(repository.findById(turnId)).updatedAt).isAfter(before)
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

    /** 판정 기준은 「마지막 진전 이후 경과」다. 총 실행 시간이면 오래 도는 정상 턴을 죽인다. */
    @Test
    fun `워치독은 진전 없는 것만 걷는다`() {
        val stale = startTurn(newChatId())
        val fresh = startTurn(newChatId())
        val now = Instant.now()
        repository.touch(stale, now.minusSeconds(600))
        repository.touch(fresh, now)

        val swept = repository.failStale(now.minusSeconds(300), now)

        assertThat(swept.map { it.id }).containsExactly(stale)
        val row = requireNotNull(repository.findById(stale))
        assertThat(row.status).isEqualTo(AgentChatTurnStatus.FAILED)
        assertThat(row.failureCode).isEqualTo(TurnFailureCode.TURN_TIMEOUT)
        assertThat(requireNotNull(repository.findById(fresh)).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    /** 사람이 30분 뒤에 눌러도 정상이다. 부분 인덱스가 `IN_PROGRESS`만 잡는다. */
    @Test
    fun `승인 대기는 워치독 대상이 아니다`() {
        val turnId = startTurn(newChatId())
        forceStatus(turnId, AgentChatTurnStatus.WAITING_APPROVAL)

        assertThat(repository.failStale(Instant.now(), Instant.now())).isEmpty()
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
        messageJpaRepository.saveAndFlush(AgentChatMessage.createUser(chatId, turnId, "질문", emptyList()))

        jdbcTemplate.update("delete from agent_chat_turns where id = ?", turnId)

        val row = messageJpaRepository.findAll().single { it.chatId == chatId }
        assertThat(row.turnId).isNull()
        assertThat(row.content).isEqualTo("질문")
    }

    @Test
    fun `대화를 지우면 턴도 같이 지워진다`() {
        val chatId = newChatId()
        val turnId = startTurn(chatId)

        agentChatJpaRepository.deleteById(chatId)
        agentChatJpaRepository.flush()

        assertThat(repository.findById(turnId)).isNull()
    }
}
