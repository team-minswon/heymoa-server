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
     * 축이 하나로 줄었다. 예전에는 노트 축과 워크스페이스 축에 각각 활성 하나였고 서로 무영향이었는데,
     * 대화가 회의록을 소유하지 않게 되면서 **유저·워크스페이스 하나**만 남았다.
     */
    @Test
    fun `새 대화 시작은 같은 워크스페이스의 기존 활성 세션만 비활성 전환한다`() {
        val f = fixture()
        val other = fixture()
        val first = service(f.userId, f.workspaceId, CreateAgentChatCommand(null))
        val second = service(f.userId, f.workspaceId, CreateAgentChatCommand(null))
        val elsewhere = service(other.userId, other.workspaceId, CreateAgentChatCommand(null))

        val rows = agentChatJpaRepository.findAll().associateBy { it.id }
        assertThat(rows.getValue(first.chatId).active).isFalse()
        assertThat(rows.getValue(second.chatId).active).isTrue()
        assertThat(rows.getValue(elsewhere.chatId).active).isTrue() // 다른 워크스페이스는 무영향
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

    @Test
    fun `같은 워크스페이스에 동시 생성 요청이 셋 겹쳐도 전부 성공하고 활성 세션은 하나만 남는다`() {
        val f = fixture()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(3)
        try {
            val futures = (1..3).map {
                executor.submit(
                    Callable {
                        start.await()
                        runCatching { service(f.userId, f.workspaceId, CreateAgentChatCommand(null)) }
                    },
                )
            }
            start.countDown()
            val results = futures.map { it.get() }

            assertThat(results).allMatch { it.isSuccess } // 재시도끼리 재충돌해도 반복 재시도로 전부 성공

            val activeChats = agentChatJpaRepository.findAll()
                .filter { it.userId == f.userId && it.workspaceId == f.workspaceId && it.active }
            assertThat(activeChats).hasSize(1)
        } finally {
            executor.shutdownNow()
        }
    }
}
