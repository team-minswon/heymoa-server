package com.heymoa.agentchat

import com.heymoa.agentchat.presentation.api.AgentChatStreamPump
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration

/**
 * 한 흐름에 걸린 값들의 **관계**를 못박는다. 하나만 바꾸면 다른 값의 전제가 조용히 깨진다.
 *
 * 계약이 정한 값(코드에 없다): web 구간 heartbeat **20초 이하**. 절대 상한 30분은 좀비 스트림 회수용이다.
 */
class AgentChatTimeoutInvariantsTest {
    @Test
    fun `heartbeat 주기는 web 계약 상한보다 짧다`() {
        // 넘으면 프록시·로드 밸런서의 유휴 타임아웃이 정상 스트림을 끊는다.
        assertThat(
            Duration.parse(AgentChatStreamPump.DEFAULT_HEARTBEAT_INTERVAL).seconds,
        ).isLessThan(WEB_HEARTBEAT_CONTRACT_MAX_SECONDS)
    }

    companion object {
        /** contracts/asyncapi-web-server.yml — server는 web에 20초 이하로 comment를 보낸다. */
        private const val WEB_HEARTBEAT_CONTRACT_MAX_SECONDS = 20L
    }
}
