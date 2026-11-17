package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.AgentChatMessageStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AgentChatTurnConcurrencyIT(
    private val startHandler: StartAgentChatTurnHandler,
    private val messageStore: AgentChatMessageStore,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private fun newChat(f: MemberWithNote): String = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)

    @Test
    fun `첫 질문이 동시에 둘 들어와도 하나만 서고 다른 하나는 409다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val start = { startHandler.start(f.userId, chatId, "질문", emptyList()) }

        val results = runConcurrently(start, start)

        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        val failure = results.single { it.isFailure }.exceptionOrNull()
        assertThat(failure).isInstanceOf(AgentChatTurnInProgressException::class.java)
        assertThat((failure as AgentChatTurnInProgressException).activeTurnId).isNotNull()

        assertThat(messageStore.findAll().filter { it.chatId == chatId }).hasSize(1)
    }
}
