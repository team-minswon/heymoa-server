package com.heymoa.agentchat.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AgentChatTurnStatusTest {
    @Test
    fun `LIVE 는 터미널 셋의 여집합이다`() {
        assertThat(AgentChatTurnStatus.LIVE)
            .containsExactlyInAnyOrder(AgentChatTurnStatus.IN_PROGRESS, AgentChatTurnStatus.WAITING_APPROVAL)
    }

    @Test
    fun `터미널에서는 다시 안 나간다`() {
        assertThat(AgentChatTurnStatus.entries.filter { it.terminal })
            .containsExactlyInAnyOrder(
                AgentChatTurnStatus.COMPLETED,
                AgentChatTurnStatus.FAILED,
                AgentChatTurnStatus.CANCELLED,
            )
    }

    @Test
    fun `정체를 모르는 실패와 거절은 재시도로 안내하지 않는다`() {
        assertThat(TurnFailureCode.entries.filterNot { it.retryable })
            .containsExactlyInAnyOrder(TurnFailureCode.UPSTREAM_REJECTED, TurnFailureCode.INTERNAL_ERROR)
    }
}
