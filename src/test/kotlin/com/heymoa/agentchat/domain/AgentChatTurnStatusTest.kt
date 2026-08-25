package com.heymoa.agentchat.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AgentChatTurnStatusTest {
    /**
     * `uq_agent_chat_turns_live`의 `WHERE status IN (...)`과 **같은 집합**이어야 한다.
     *
     * 갈리면 409가 새기 시작하고, 목록의 진행 배지가 끝난 턴을 도는 것으로 그린다. 그래서 값을
     * 손으로 나열하지 않고 [AgentChatTurnStatus.terminal]에서 뒤집는데, 뒤집은 결과가 실제로
     * 무엇인지는 이 검사만 붙든다.
     */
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

    /**
     * 「지금 다시 눌러도 되나」는 언제나 현재 정책이다. 저장된 값이 아니라 이 표가 답한다 —
     * 컬럼으로 두면 정책이 바뀔 때 옛 행이 옛 정책으로 굳는다.
     */
    @Test
    fun `정체를 모르는 실패와 거절은 재시도로 안내하지 않는다`() {
        assertThat(TurnFailureCode.entries.filterNot { it.retryable })
            .containsExactlyInAnyOrder(TurnFailureCode.UPSTREAM_REJECTED, TurnFailureCode.INTERNAL_ERROR)
    }

    @Test
    fun `실패 코드는 일곱이고 닫혀 있다`() {
        assertThat(TurnFailureCode.entries).hasSize(7)
    }
}
