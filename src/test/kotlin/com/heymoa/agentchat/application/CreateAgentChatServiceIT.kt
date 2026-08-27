package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class CreateAgentChatServiceIT(
    private val service: CreateAgentChatService,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private fun fixture() = fixtures.memberWithNote()

    /**
     * ★ **새 대화를 만들어도 앞 대화가 그대로 있다.** 「워크스페이스당 활성 대화 하나」가
     * 걷히면서 비활성 전환도 함께 사라졌다 — **범위가 대화마다 다르면 대화도 여럿이어야 한다.**
     */
    @Test
    fun `새 대화를 만들어도 앞 대화가 그대로 있다`() {
        val f = fixture()
        val first = service(f.userId, f.workspaceId, CreateAgentChatCommand(null))

        val second = service(f.userId, f.workspaceId, CreateAgentChatCommand(null))

        val ids = agentChatJpaRepository.findAll()
            .filter { it.userId == f.userId && it.workspaceId == f.workspaceId }
            .map { it.id }
        assertThat(ids).containsExactlyInAnyOrder(first.chatId, second.chatId)
    }

    @Test
    fun `워크스페이스 비멤버는 세션을 만들 수 없다`() {
        val f = fixture()
        val outsider = fixture()
        assertThatThrownBy {
            service(outsider.userId, f.workspaceId, CreateAgentChatCommand(null))
        }.isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    /** 없는 워크스페이스와 남의 워크스페이스를 **같은 오류로 접는다** — 갈라 답하면 존재가 샌다. */
    @Test
    fun `없는 워크스페이스도 같은 404다`() {
        val f = fixture()
        assertThatThrownBy {
            service(f.userId, "0000000000000", CreateAgentChatCommand(null))
        }.isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    /**
     * ★ **동시 3건이 대화 3개를 만드는 것이 이제 정답이다.** 실패도 재시도도 없다 —
     * 그 재시도 루프가 존재하던 이유가 부분 유니크 인덱스 하나였고 그것이 사라졌다.
     */
    @Test
    fun `동시에 여러 번 만들면 그만큼 만들어진다`() {
        val f = fixture()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val futures = (1..4).map {
                executor.submit(
                    Callable {
                        start.await()
                        runCatching { service(f.userId, f.workspaceId, CreateAgentChatCommand(null)) }
                    },
                )
            }
            start.countDown()
            val results = futures.map { it.get() }

            assertThat(results).allMatch { it.isSuccess }
            assertThat(results.map { it.getOrThrow().chatId }.toSet()).hasSize(4)
        } finally {
            executor.shutdownNow()
        }
    }
}
