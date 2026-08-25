package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * **발급의 정본이 DB 인 것이 요점이다.** 순수 메모리면 재시작할 때 커서가 뒤로 가서
 * **남은 이벤트를 조용히 전부 버린다** — 오류가 안 나는 종류다.
 *
 * 대신 이벤트마다 UPDATE 하면 답 한 번에 수백 UPDATE 가 나므로, 블록을 떼어 그 안은 메모리로
 * 발급한다. 잔여분을 버려 번호에 구멍이 나는데, 커서가 「이보다 큰 것만」이라 무해하다 —
 * 로그가 요구하는 것은 촘촘함이 아니라 **순서**다.
 */
class AgentChatSeqAllocatorIT(
    private val allocator: AgentChatSeqAllocator,
    private val agentChatRepository: AgentChatRepository,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private fun newChatId(): String {
        val f = fixtures.memberWithNote()
        return requireNotNull(agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, null)).id)
    }

    private fun ceilingOf(chatId: String): Long = requireNotNull(agentChatJpaRepository.findByIdOrNull(chatId)).lastSeq

    /** 새 인스턴스 = 재시작. 블록을 새로 떼므로 앞선 번호를 다시 안 준다. */
    private fun restarted() = AgentChatSeqAllocator(agentChatRepository)

    @Test
    fun `번호가 1 부터 하나씩 는다`() {
        val chatId = newChatId()

        assertThat((1..3).map { allocator.next(chatId) }).containsExactly(1L, 2L, 3L)
    }

    @Test
    fun `재시작해도 번호가 뒤로 안 간다`() {
        val chatId = newChatId()
        val before = (1..5).map { allocator.next(chatId) }.last()

        val after = restarted().next(chatId)

        assertThat(after).isGreaterThan(before)
    }

    /** 이벤트마다 UPDATE 하면 답 한 번에 수백 UPDATE 가 난다. */
    @Test
    fun `블록 안에서는 DB 를 안 친다`() {
        val chatId = newChatId()
        allocator.next(chatId)
        val ceiling = ceilingOf(chatId)

        repeat(AgentChatSeqAllocator.SEQ_BLOCK_SIZE.toInt() - 1) { allocator.next(chatId) }

        assertThat(ceilingOf(chatId)).isEqualTo(ceiling)
    }

    @Test
    fun `블록을 소진하면 다음 블록을 뗀다`() {
        val chatId = newChatId()

        repeat(AgentChatSeqAllocator.SEQ_BLOCK_SIZE.toInt() + 1) { allocator.next(chatId) }

        assertThat(ceilingOf(chatId)).isEqualTo(AgentChatSeqAllocator.SEQ_BLOCK_SIZE * 2)
    }

    /** 전역 번호면 관계없는 대화의 변화가 커서를 밀어 **대화 하나가 늘 뒤처져 보인다.** */
    @Test
    fun `대화가 다르면 번호가 서로 안 섞인다`() {
        val a = newChatId()
        val b = newChatId()

        assertThat(allocator.next(a)).isEqualTo(allocator.next(b))
    }

    /**
     * 번호가 겹치면 로그가 같은 자리를 두 번 가리키고, 재생이 그 위에 선다.
     * 대화 키 단위 직렬화가 그것을 막는다.
     */
    @Test
    fun `동시에 발급해도 번호가 안 겹친다`() {
        val chatId = newChatId()
        val count = AgentChatSeqAllocator.SEQ_BLOCK_SIZE.toInt() + 200
        val pool = Executors.newFixedThreadPool(8)
        try {
            val issued = (1..count).map { pool.submit(Callable { allocator.next(chatId) }) }
                .map { it.get(30, TimeUnit.SECONDS) }

            assertThat(issued.toSet()).hasSize(count)
            assertThat(issued.max()).isEqualTo(count.toLong())
        } finally {
            pool.shutdownNow()
        }
    }

    /**
     * **블록을 뗄 때가 곧 그 대화에 활동이 있을 때**다. 같은 UPDATE 가 `updated_at` 을 같이
     * 밀어, 목록 정렬이 참이 되는 자리가 여기 하나이고 **쿼리가 안 늘어난다**(APP-488).
     */
    @Test
    fun `블록을 뗄 때 대화의 갱신 시각이 밀린다`() {
        val chatId = newChatId()
        val before = requireNotNull(agentChatJpaRepository.findByIdOrNull(chatId)).updatedAt

        allocator.next(chatId)

        assertThat(requireNotNull(agentChatJpaRepository.findByIdOrNull(chatId)).updatedAt).isAfter(before)
    }
}
