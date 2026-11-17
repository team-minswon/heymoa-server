package com.heymoa.agentchat

import com.heymoa.agentchat.presentation.api.AgentChatStreamPump
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration

class AgentChatTimeoutInvariantsTest {
    @Test
    fun `heartbeat 주기는 web 계약 상한보다 짧다`() {
        // 넘으면 프록시·로드 밸런서의 유휴 타임아웃이 정상 스트림을 끊습니다.
        assertThat(
            Duration.parse(AgentChatStreamPump.DEFAULT_HEARTBEAT_INTERVAL).seconds,
        ).isLessThan(WEB_HEARTBEAT_CONTRACT_MAX_SECONDS)
    }

    companion object {
        private const val WEB_HEARTBEAT_CONTRACT_MAX_SECONDS = 20L
    }
}
