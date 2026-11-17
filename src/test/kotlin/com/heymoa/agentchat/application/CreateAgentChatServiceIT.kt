package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.AgentChatStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CreateAgentChatServiceIT(
    private val service: CreateAgentChatService,
    private val agentChatStore: AgentChatStore,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {

    @Test
    fun `새 대화를 만들어도 앞 대화가 그대로 있다`() {
        val f = fixtures.memberWithNote()
        val first = service(f.userId, f.workspaceId, CreateAgentChatCommand(null))

        val second = service(f.userId, f.workspaceId, CreateAgentChatCommand(null))

        val ids = agentChatStore.findAll()
            .filter { it.userId == f.userId && it.workspaceId == f.workspaceId }
            .map { it.id }
        assertThat(ids).containsExactlyInAnyOrder(first.chatId, second.chatId)
    }

    @Test
    fun `워크스페이스 비멤버는 세션을 만들 수 없다`() {
        val f = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()
        assertThatThrownBy {
            service(outsider.userId, f.workspaceId, CreateAgentChatCommand(null))
        }.isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    @Test
    fun `없는 워크스페이스도 같은 404다`() {
        val f = fixtures.memberWithNote()
        assertThatThrownBy {
            service(f.userId, "0000000000000", CreateAgentChatCommand(null))
        }.isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    @Test
    fun `동시에 여러 번 만들면 그만큼 만들어진다`() {
        val f = fixtures.memberWithNote()
        val create = { service(f.userId, f.workspaceId, CreateAgentChatCommand(null)) }

        val results = runConcurrently(create, create, create, create)

        assertThat(results).allMatch { it.isSuccess }
        assertThat(results.map { it.getOrThrow().chatId }.toSet()).hasSize(4)
    }
}
